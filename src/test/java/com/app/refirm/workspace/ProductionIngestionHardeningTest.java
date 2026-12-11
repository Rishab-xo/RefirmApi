package com.app.refirm.workspace;

import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.ingestion.*;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.CaseDocumentOkfRetriever;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.StorageObjectDeleter;
import com.app.refirm.workspace.service.WorkspaceAssistantService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductionIngestionHardeningTest {

    private final OcrQualityGate qualityGate = new OcrQualityGate();

    // ─── PART 1.1: 0-byte, Encrypted, Corrupt, Unsupported Binary ───

    @Test
    @DisplayName("0-byte, encrypted, truncated-EOF, and unsupported binary files fail fast with exact IngestionStatus and 0 Vision calls")
    void intakeValidationFailsFastWithGranularStatuses() throws Exception {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_1";
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);
        PageOcrProvider vision = mock(PageOcrProvider.class);
        when(vision.isAvailable()).thenReturn(true);
        when(vision.getProviderModelName()).thenReturn("gemini-3.5-flash-lite");

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(docRepo.save(any())).thenAnswer(returnsFirstArg());

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, vision);
        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                extractor, qualityGate, indexer, null, null, null, null, vision, null
        );

        // 1. 0-byte file
        WorkspaceDocument emptyDoc = orchestrator.ingestDocument(wsId, userId, "empty.pdf", DocumentType.EVIDENCE_OTHER, new byte[0]);
        assertThat(emptyDoc.getIngestionStatus()).isEqualTo(IngestionStatus.FAILED_EMPTY_FILE);

        // 2. Password-protected PDF
        byte[] encryptedPdf = createEncryptedPdf("REFIRM2026");
        WorkspaceDocument encryptedDoc = orchestrator.ingestDocument(wsId, userId, "locked.pdf", DocumentType.EVIDENCE_OTHER, encryptedPdf);
        assertThat(encryptedDoc.getIngestionStatus()).isEqualTo(IngestionStatus.FAILED_PASSWORD_PROTECTED);

        // 3. Truncated EOF PDF
        byte[] truncatedPdf = "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nstream\nabc".getBytes(StandardCharsets.ISO_8859_1);
        WorkspaceDocument corruptDoc = orchestrator.ingestDocument(wsId, userId, "corrupt.pdf", DocumentType.EVIDENCE_OTHER, truncatedPdf);
        assertThat(corruptDoc.getIngestionStatus()).isEqualTo(IngestionStatus.FAILED_CORRUPTED);

        // 4. Unsupported binary (.exe / PE header)
        byte[] exeBytes = new byte[]{'M', 'Z', 0x00, 0x01, 0x02, 0x03};
        WorkspaceDocument exeDoc = orchestrator.ingestDocument(wsId, userId, "payload.exe", DocumentType.EVIDENCE_OTHER, exeBytes);
        assertThat(exeDoc.getIngestionStatus()).isEqualTo(IngestionStatus.FAILED_UNSUPPORTED_FORMAT);

        verify(vision, never()).transcribePageImage(anyInt(), any(), anyString());
        verify(vision, never()).transcribePageWithResult(anyInt(), any(), anyString(), any());
        verifyNoInteractions(indexer);
    }

    // ─── PART 1.2: Blank & Faint Scanner-Dust Page Gate ───

    @Test
    @DisplayName("Empty stream page and faint scanner-dust page are marked BLANK_SKIPPED with 0 Vision calls")
    void blankAndDustPagesSkippedWithoutVisionCalls() throws Exception {
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument()) {
            // Page 1: Valid digital text
            PDPage p1 = new PDPage(PDRectangle.A4);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 12);
                cs.newLineAtOffset(50, 750);
                cs.showText("O.S. NO. 402 / 2025 Plaintiff Ananya Deshpande operative order dated 18.02.2026.");
                cs.endText();
            }

            // Page 2: Completely blank (0 objects, no content stream)
            doc.addPage(new PDPage(PDRectangle.A4));

            // Page 3: Faint scanner dust (< 0.05% ink density)
            PDPage p3 = new PDPage(PDRectangle.A4);
            doc.addPage(p3);
            BufferedImage dustImg = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = dustImg.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 600, 800);
            g.setColor(new Color(80, 80, 80));
            g.fillRect(150, 200, 3, 3); // tiny dust speck
            g.fillRect(400, 500, 2, 2);
            g.dispose();
            PDImageXObject pdDust = LosslessFactory.createFromImage(doc, dustImg);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p3)) {
                cs.drawImage(pdDust, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }

            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                doc.save(baos);
                pdfBytes = baos.toByteArray();
            }
        }

        AtomicInteger visionCalls = new AtomicInteger(0);
        PageOcrProvider mockVision = (pageNumber, imageBytes, mimeType) -> {
            visionCalls.incrementAndGet();
            return "Should never be called";
        };

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, mockVision);
        List<ExtractedPage> pages = extractor.extractPages("mixed_blank.pdf", pdfBytes);

        assertThat(visionCalls.get()).isZero();
        assertThat(pages).hasSize(3);
        assertThat(pages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_PDFBOX);
        assertThat(pages.get(1).extractionSource()).isEqualTo(ExtractedPage.SOURCE_BLANK_SKIPPED);
        assertThat(pages.get(2).extractionSource()).isEqualTo(ExtractedPage.SOURCE_BLANK_SKIPPED);

        OcrQualityGate.QualityCheckResult gate = qualityGate.evaluate(pages);
        assertThat(gate.passed()).isTrue();
        assertThat(gate.sanitizedPages().get(1).extractionSource()).isEqualTo(ExtractedPage.SOURCE_BLANK_SKIPPED);
        assertThat(gate.sanitizedPages().get(1).illegible()).isFalse();
        assertThat(gate.sanitizedPages().get(2).extractionSource()).isEqualTo(ExtractedPage.SOURCE_BLANK_SKIPPED);
        assertThat(gate.sanitizedPages().get(2).illegible()).isFalse();
    }

    // ─── PART 1.3: Indic \p{M} Combining Marks, Ink-vs.-Output 180° Recovery, Repetition Loop ───

    @Test
    @DisplayName("Indic combining marks count accurately and NFC normalization is applied")
    void indicCombiningMarksAndNfcScoring() {
        String kannada = "ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ ಬೆಂಗಳೂರು ಬಸವರಾಜ ಪಾಟೀಲ್ 18422 / 2025";
        String nfd = Normalizer.normalize(kannada, Normalizer.Form.NFD);
        int countNfc = OcrQualityGate.countAlphanumeric(kannada);
        int countNfd = OcrQualityGate.countAlphanumeric(nfd);

        assertThat(countNfc).isGreaterThanOrEqualTo(45);
        assertThat(countNfd).isGreaterThanOrEqualTo(45);

        OcrQualityGate.PageQualityResult res = qualityGate.evaluateSinglePage(1, kannada);
        assertThat(res.verdict()).isEqualTo(OcrQualityGate.PageVerdict.CLEAN);
    }

    @Test
    @DisplayName("Ink-vs-Output triggers 180-degree recovery on sparse stub and falls back to illegible if retry also fails")
    void inkVsOutputTriggers180RetryAndMarksIllegibleOnFailure() throws Exception {
        byte[] inkyPdf = createInkyScannedPdf("VERIFICATION & COUNSEL SIGNATURE");

        // Case 1: Primary returns stub, 180-degree retry succeeds
        AtomicInteger attempts = new AtomicInteger(0);
        PageOcrProvider recoveringVision = new PageOcrProvider() {
            @Override
            public String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType) {
                return transcribePageWithResult(pageNumber, imageBytes, mimeType, OcrResolutionHint.STANDARD).text();
            }

            @Override
            public OcrTranscriptionResult transcribePageWithResult(
                    int pageNumber, byte[] imageBytes, String mimeType, OcrResolutionHint hint
            ) {
                if (attempts.incrementAndGet() == 1) {
                    return new OcrTranscriptionResult("[ORIENTATION_PAGE_3_INVERTED_180_DEG]", 0);
                }
                assertThat(hint).isEqualTo(OcrResolutionHint.HIGH);
                return new OcrTranscriptionResult(
                        "VERIFICATION & COUNSEL SIGNATURE\nAdvocate Kavitha Menon\nEnrolment No. KAR/2291/2014\n" +
                        "Take notice that payment of Rs. 12,50,000/- with 18% p.a. interest is demanded within 15 days.",
                        0
                );
            }
        };

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, recoveringVision);
        List<ExtractedPage> recoveredPages = extractor.extractPages("inverted_ok.pdf", inkyPdf);
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(recoveredPages.get(0).illegible()).isFalse();
        assertThat(recoveredPages.get(0).rawText()).contains("Kavitha Menon", "KAR/2291/2014");
        assertThat(recoveredPages.get(0).ocrRetries()).isEqualTo(1);

        // Case 2: Both primary and 180-degree retry return stub -> MUST mark illegible=true
        PageOcrProvider failingVision = (pageNumber, imageBytes, mimeType) -> "[ORIENTATION_PAGE_3_INVERTED_180_DEG]";
        PdfBoxDocumentPageExtractor failingExtractor = new PdfBoxDocumentPageExtractor(qualityGate, failingVision);
        List<ExtractedPage> failedPages = failingExtractor.extractPages("inverted_fail.pdf", inkyPdf);

        assertThat(failedPages.get(0).illegible()).isTrue();
        assertThat(failedPages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_ILLEGIBLE);
        assertThat(failedPages.get(0).rawText()).isEqualTo("[ILLEGIBLE_SCAN_PAGE_1]");
    }

    @Test
    @DisplayName("Repetition-loop detector rejects pathological VLM loops")
    void repetitionLoopDetectorFlagsLoops() {
        StringBuilder loop = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            loop.append("The Lessee shall pay monthly rent on the 7th day.\n");
        }
        assertThat(OcrQualityGate.isRepetitionLoop(loop.toString())).isTrue();

        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, loop.toString(), ExtractedPage.SOURCE_VISION_LLM, false, 0.05, 0)
        );
        OcrQualityGate.QualityCheckResult gate = qualityGate.evaluate(pages);
        assertThat(gate.passed()).isFalse();
        assertThat(gate.sanitizedPages().get(0).illegible()).isTrue();
    }

    // ─── PART 1.4: <del> Stripping, Placeholder-to-null Sanitization, Dual-Script ───

    @Test
    @DisplayName("OKF indexer strips <del> tags from LLM input and sanitizes placeholder strings to null")
    void okfIndexerStripsDeletedSpansAndSanitizesPlaceholders() throws Exception {
        String llmJson = """
                {
                  "executiveGist": "Amended lease deed.",
                  "keyEntities": ["ಬಸವರಾಜ ಪಾಟೀಲ್ (Basavaraj Patil)", "Not stated"],
                  "importantDates": ["01.10.2025", "N/A"],
                  "monetaryAmounts": ["Rs. 1,45,000 per month", "Rs. 12,00,000"],
                  "topicPagePins": {"rent_amendment": [1]},
                  "chronologyOfEvents": ["01.10.2025: Executed"],
                  "keyPartiesAndRoles": ["Ashok Kulkarni — Lessor"],
                  "financialAndReliefFigures": ["Rs. 1,45,000"],
                  "extractedFacts": {
                    "domain": "CIVIL_PROPERTY",
                    "claimantName": "Not stated",
                    "oppositeParties": ["M/s Zenith Cloud Technologies Pvt. Ltd.", "Unknown"],
                    "estimatedFinancialLoss": 0,
                    "location": "N/A"
                  }
                }
                """;

        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        when(chatClient.prompt().system(anyString()).user(userPromptCaptor.capture()).call().content())
                .thenReturn(llmJson);

        OpenAiDocumentOkfIndexer indexer = new OpenAiDocumentOkfIndexer(chatClient, new ObjectMapper());
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(
                        1,
                        "Rent is <del>Rs. 1,20,000/-</del> <ins>Rs. 1,45,000/-</ins> and deposit is <del>Rs. 10,00,000/-</del> <ins>Rs. 12,00,000/-</ins>.",
                        ExtractedPage.SOURCE_VISION_LLM,
                        false
                ),
                new ExtractedPage(2, "[BLANK_PAGE_2]", ExtractedPage.SOURCE_BLANK_SKIPPED, false, 0.0, 0)
        );

        DocumentOkfIndexer.IndexingOutput out = indexer.indexDocument("lease.pdf", DocumentType.CONTRACT_AGREEMENT, pages);

        // LLM prompt must NOT contain struck-out <del> text or BLANK_SKIPPED pages
        String sentPrompt = userPromptCaptor.getValue();
        assertThat(sentPrompt).doesNotContain("1,20,000").doesNotContain("10,00,000").doesNotContain("BLANK_PAGE_2");
        assertThat(sentPrompt).contains("1,45,000").contains("12,00,000");

        // Placeholders sanitized to null / removed from lists; dual-script preserved
        assertThat(out.manifest().keyEntities()).containsExactly("ಬಸವರಾಜ ಪಾಟೀಲ್ (Basavaraj Patil)");
        assertThat(out.manifest().importantDates()).containsExactly("01.10.2025");
        assertThat(out.extractedFacts().claimant()).isNull();
        assertThat(out.extractedFacts().oppositeParties()).extracting(p -> p.name())
                .containsExactly("M/s Zenith Cloud Technologies Pvt. Ltd.");
        assertThat(out.ruleFacts().location()).isNull();
    }

    // ─── PART 1.5: Indian Currency & Legal ID Tokenization, Page 1 Pinning, Illegible UX ───

    @Test
    @DisplayName("Retriever preserves Indian currency & legal IDs, drops '000' noise, and avoids unconditional Page 1 pinning")
    void retrieverPreservesCompoundTokensAndAvoidsPage1Pollution() {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_1";
        UUID docId = UUID.randomUUID();

        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setDocumentId(docId);
        doc.setWorkspaceId(wsId);
        doc.setClerkUserId(userId);
        doc.setFileName("11_regional.pdf");
        doc.setTotalPages(3);
        doc.setIngestionStatus(IngestionStatus.READY);
        doc.setIncludedInCaseContext(true);
        doc.setOkfManifest(new DocumentOkfManifest(
                "Regional orders",
                List.of("Sri. Basavaraj Patil", "M. Karthikeyan"),
                List.of("11.03.2023"),
                List.of("Rs. 84,50,000/- — Consideration"),
                Map.of("property_registration_extract", List.of(2))
        ));

        WorkspaceDocumentPage p1 = new WorkspaceDocumentPage();
        p1.setDocumentId(docId);
        p1.setWorkspaceId(wsId);
        p1.setPageNumber(1);
        p1.setPageMarkdown("ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ 18422 / 2025 Survey No. 142/2 ಬಸವರಾಜ ಪಾಟೀಲ್");

        WorkspaceDocumentPage p2 = new WorkspaceDocumentPage();
        p2.setDocumentId(docId);
        p2.setWorkspaceId(wsId);
        p2.setPageNumber(2);
        p2.setPageMarkdown("சென்னை உயர் நீதிமன்றம் Document No. 4819 / 2025 Rs. 84,50,000/- வேளச்சேரி");

        WorkspaceDocumentPage p3 = new WorkspaceDocumentPage();
        p3.setDocumentId(docId);
        p3.setWorkspaceId(wsId);
        p3.setPageNumber(3);
        p3.setPageMarkdown("मुंबई उच्च न्यायालय 912 / 2025 Gat No. 218/A हिंजवडी");

        List<WorkspaceDocumentPage> allPages = List.of(p1, p2, p3);

        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(wsId, userId))
                .thenReturn(List.of(doc));
        when(pageRepo.findTop10ByWorkspaceIdAndDocumentIdInAndPageMarkdownContainingIgnoreCaseOrderByPageNumberAsc(
                eq(wsId), anyCollection(), anyString()
        )).thenAnswer(inv -> {
            String kw = inv.<String>getArgument(2).toLowerCase(Locale.ROOT);
            return allPages.stream()
                    .filter(pg -> pg.getPageMarkdown().toLowerCase(Locale.ROOT).contains(kw))
                    .toList();
        });
        when(pageRepo.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(eq(docId), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<Integer> nums = inv.getArgument(1);
                    return allPages.stream().filter(pg -> nums.contains(pg.getPageNumber())).toList();
                });

        CaseDocumentOkfRetriever retriever = new CaseDocumentOkfRetriever(docRepo, pageRepo);

        List<WorkspaceDocumentPage> tamilPages = retriever.retrievePinnedPages(
                wsId, userId, "சென்னை உயர் நீதிமன்றம் 4819 84,50,000 வேளச்சேரி"
        );
        assertThat(tamilPages).extracting(WorkspaceDocumentPage::getPageNumber).containsExactly(2);

        List<WorkspaceDocumentPage> marathiPages = retriever.retrievePinnedPages(
                wsId, userId, "मुंबई उच्च न्यायालय 912 218/A हिंजवडी"
        );
        assertThat(marathiPages).extracting(WorkspaceDocumentPage::getPageNumber).containsExactly(3);
    }

    @Test
    @DisplayName("WorkspaceAssistantService propagates ILLEGIBLE_PAGE_WARNING into prompt when retrieved pages are illegible")
    void assistantPropagatesIllegiblePageWarning() {
        UUID wsId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        String userId = "advocate_1";

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setChatHistory(new ArrayList<>());

        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setDocumentId(docId);
        doc.setWorkspaceId(wsId);
        doc.setClerkUserId(userId);
        doc.setFileName("blurry_notice.pdf");
        doc.setIngestionStatus(IngestionStatus.READY);
        doc.setIncludedInCaseContext(true);
        doc.setOkfManifest(DocumentOkfManifest.empty());

        WorkspaceDocumentPage illegiblePage = new WorkspaceDocumentPage();
        illegiblePage.setDocumentId(docId);
        illegiblePage.setWorkspaceId(wsId);
        illegiblePage.setPageNumber(2);
        illegiblePage.setExtractionSource(ExtractedPage.SOURCE_ILLEGIBLE);
        illegiblePage.setIllegible(true);
        illegiblePage.setPageMarkdown("[ILLEGIBLE_SCAN_PAGE_2]");

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        CaseDocumentOkfRetriever retriever = mock(CaseDocumentOkfRetriever.class);
        ChatClient chatClient = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec reqSpec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec respSpec = mock(ChatClient.CallResponseSpec.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(wsRepo.save(any())).thenAnswer(returnsFirstArg());
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(wsId, userId))
                .thenReturn(List.of(doc));
        when(retriever.retrievePinnedPages(wsId, userId, "What is on page 2?")).thenReturn(List.of(illegiblePage));

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        when(chatClient.prompt()).thenReturn(reqSpec);
        when(reqSpec.user(promptCaptor.capture())).thenReturn(reqSpec);
        when(reqSpec.call()).thenReturn(respSpec);
        when(respSpec.content()).thenReturn("Page 2 of blurry_notice.pdf could not be read.");

        WorkspaceAssistantService assistant = new WorkspaceAssistantService(wsRepo, docRepo, retriever, chatClient);
        assistant.askWorkspaceAssistant(wsId, userId, "What is on page 2?");

        assertThat(promptCaptor.getValue()).contains("ILLEGIBLE_PAGE_WARNING", "blurry_notice.pdf", "Page 2");
    }

    // ─── PART 2.1 & 2.2: EXIF Orientation, Image Downscaling & DPI Clamping ───

    @Test
    @DisplayName("EXIF orientation parsing rotates upright and oversized blueprint DPI is clamped safely")
    void exifOrientationAndDpiClamping() throws Exception {
        // 1. A0-sized PDF page (2384 x 3370 pts = ~33.1" x 46.8") -> 220 DPI would be ~75MP -> must clamp below 20MP
        try (PDDocument doc = new PDDocument()) {
            PDPage a0 = new PDPage(new PDRectangle(2384f, 3370f));
            doc.addPage(a0);
            float clampedDpi = ImagePreprocessor.computeClampedDpi(a0, 220f, 20_000_000L);
            assertThat(clampedDpi).isLessThan(220f).isGreaterThanOrEqualTo(72f);
            double pixels = (2384.0 / 72.0 * clampedDpi) * (3370.0 / 72.0 * clampedDpi);
            assertThat(pixels).isLessThanOrEqualTo(20_000_000.0);
        }

        // 2. Synthetic JPEG with EXIF Orientation=6 (90° CW)
        byte[] jpegWithExif6 = createJpegWithExifOrientation(120, 80, 6);
        assertThat(ImagePreprocessor.readExifOrientation(jpegWithExif6)).isEqualTo(6);
        ImagePreprocessor.PreparedImage prepared = ImagePreprocessor.prepareStandaloneImage(jpegWithExif6, "image/jpeg");
        try {
            assertThat(prepared.image().getWidth()).isEqualTo(80);
            assertThat(prepared.image().getHeight()).isEqualTo(120);
        } finally {
            prepared.image().flush();
        }
    }

    // ─── PART 1.6 & 2.6: Same-Workspace Idempotency, Cross-Workspace Blob Safety & 200-Page Cache Benchmark ───

    @Test
    @DisplayName("Same-workspace SHA-256 duplicate is idempotent, cache hit invokes zero extract/index interactions, and blob deletion checks refcount")
    void idempotencyBlobSafetyAnd200PageBenchmark() throws Exception {
        UUID ws1 = UUID.randomUUID();
        UUID ws2 = UUID.randomUUID();
        String userId = "advocate_1";

        LegalWorkspace w1 = new LegalWorkspace();
        w1.setWorkspaceId(ws1);
        w1.setClerkUserId(userId);
        LegalWorkspace w2 = new LegalWorkspace();
        w2.setWorkspaceId(ws2);
        w2.setClerkUserId(userId);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);
        StorageObjectDeleter blobDeleter = mock(StorageObjectDeleter.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(ws1, userId)).thenReturn(Optional.of(w1));
        when(wsRepo.findByWorkspaceIdAndClerkUserId(ws2, userId)).thenReturn(Optional.of(w2));
        when(wsRepo.save(any())).thenAnswer(returnsFirstArg());
        when(docRepo.save(any())).thenAnswer(returnsFirstArg());
        when(pageRepo.saveAll(any())).thenAnswer(inv -> {
            List<WorkspaceDocumentPage> list = new ArrayList<>();
            inv.<Iterable<WorkspaceDocumentPage>>getArgument(0).forEach(list::add);
            return list;
        });

        // Generate real 200-page digital PDF
        byte[] pdf200 = create200PageDigitalPdf();
        DocumentOkfIndexer mockIndexer = mock(DocumentOkfIndexer.class);
        when(mockIndexer.indexDocument(anyString(), any(), anyList())).thenReturn(
                new DocumentOkfIndexer.IndexingOutput(
                        new DocumentOkfManifest("200-page bundle", List.of("Party A"), List.of("2025-01-01"), List.of("INR 1,00,000"), Map.of("bundle", List.of(1, 200))),
                        null, null, null
                )
        );
        PdfBoxDocumentPageExtractor realExtractor = new PdfBoxDocumentPageExtractor(qualityGate, null);

        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                realExtractor, qualityGate, mockIndexer, null, null, null, null, null, blobDeleter
        );

        // First ingest of 200-page PDF
        WorkspaceDocument firstDoc = orchestrator.ingestDocument(ws1, userId, "bundle_200.pdf", DocumentType.EVIDENCE_OTHER, pdf200);
        firstDoc.setStorageObjectKey("r2://bucket/bundle_200.pdf");
        assertThat(firstDoc.getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(firstDoc.getTotalPages()).isEqualTo(200);
        assertThat(firstDoc.getIngestionTelemetry().pdfboxPages()).isEqualTo(200);
        assertThat(firstDoc.getIngestionTelemetry().visionOcrPages()).isZero();

        // Same-workspace duplicate upload -> idempotent return (no new doc saved)
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                eq(ws1), eq(userId), eq(firstDoc.getSha256Hash()), anyCollection()))
                .thenReturn(Optional.of(firstDoc));

        WorkspaceDocument dupSameWs = orchestrator.ingestDocument(ws1, userId, "bundle_200_copy.pdf", DocumentType.EVIDENCE_OTHER, pdf200);
        assertThat(dupSameWs).isSameAs(firstDoc);
        verify(docRepo, times(1)).save(any());

        // Cross-workspace cache hit -> verifyNoInteractions on extractor/qualityGate/indexer & < 200ms
        DocumentPageExtractor spyExtractor = mock(DocumentPageExtractor.class);
        OcrQualityGate spyGate = mock(OcrQualityGate.class);
        DocumentOkfIndexer spyIndexer = mock(DocumentOkfIndexer.class);
        WorkspaceOrchestratorService cachedOrchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                spyExtractor, spyGate, spyIndexer, null, null, null, null, null, blobDeleter
        );

        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                eq(ws2), eq(userId), eq(firstDoc.getSha256Hash()), anyCollection()))
                .thenReturn(Optional.empty());
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                eq(userId), eq(firstDoc.getSha256Hash()), anyCollection()))
                .thenReturn(Optional.of(firstDoc));
        when(pageRepo.findByDocumentIdOrderByPageNumberAsc(firstDoc.getDocumentId())).thenReturn(List.of());

        long cacheStartNs = System.nanoTime();
        WorkspaceDocument clonedWs2 = cachedOrchestrator.ingestDocument(ws2, userId, "bundle_200.pdf", DocumentType.EVIDENCE_OTHER, pdf200);
        long cacheElapsedMs = (System.nanoTime() - cacheStartNs) / 1_000_000L;

        assertThat(clonedWs2.getStorageObjectKey()).isEqualTo("r2://bucket/bundle_200.pdf");
        assertThat(cacheElapsedMs).isLessThan(200L);
        verifyNoInteractions(spyExtractor, spyGate, spyIndexer);

        // Blob deletion safety: deleting ws1 doc while ws2 clone still exists must NOT delete R2 blob
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(firstDoc.getDocumentId(), ws1, userId))
                .thenReturn(Optional.of(firstDoc));
        when(docRepo.existsByStorageObjectKeyAndDocumentIdNot("r2://bucket/bundle_200.pdf", firstDoc.getDocumentId()))
                .thenReturn(true);
        cachedOrchestrator.deleteDocument(ws1, firstDoc.getDocumentId(), userId);
        verify(blobDeleter, never()).deleteObject(anyString());

        // Deleting last clone (ws2) DOES delete R2 blob
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(clonedWs2.getDocumentId(), ws2, userId))
                .thenReturn(Optional.of(clonedWs2));
        when(docRepo.existsByStorageObjectKeyAndDocumentIdNot("r2://bucket/bundle_200.pdf", clonedWs2.getDocumentId()))
                .thenReturn(false);
        cachedOrchestrator.deleteDocument(ws2, clonedWs2.getDocumentId(), userId);
        verify(blobDeleter, times(1)).deleteObject("r2://bucket/bundle_200.pdf");
    }

    // ─── PART 2.3: Transient Vision Retry vs Non-Retryable 401 ───

    @Test
    @DisplayName("SpringAiVisionPageOcrService retries 429 transient failures and does not retry 401 unauthorized")
    void visionOcrRetryPolicy() {
        assertThat(SpringAiVisionPageOcrService.isTransientFailure(
                new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE))).isTrue();
        assertThat(SpringAiVisionPageOcrService.isTransientFailure(
                new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS))).isTrue();
        assertThat(SpringAiVisionPageOcrService.isTransientFailure(
                new HttpClientErrorException(HttpStatus.UNAUTHORIZED))).isFalse();
        assertThat(SpringAiVisionPageOcrService.isTransientFailure(
                new HttpClientErrorException(HttpStatus.BAD_REQUEST))).isFalse();
    }

    @Test
    @DisplayName("Valid WebP container passes through to Vision OCR; truncated WebP rejects cleanly as FAILED_CORRUPTED")
    void webpPassthroughAndTruncatedRejection() {
        byte[] validWebp = new byte[]{
                'R', 'I', 'F', 'F', 16, 0, 0, 0,
                'W', 'E', 'B', 'P', 'V', 'P', '8', ' ',
                4, 0, 0, 0, 0, 0, 0, 0
        };
        PageOcrProvider mockVision = (pageNum, bytes, mime) -> {
            assertThat(mime).isEqualTo("image/webp");
            return "FIR No. 114/2025 dated 14.08.2025 registered at Indiranagar Police Station for Rs. 5,00,000/-";
        };
        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, mockVision);
        List<ExtractedPage> pages = extractor.extractPages("evidence.webp", validWebp);
        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_VISION_LLM);
        assertThat(pages.get(0).illegible()).isFalse();

        byte[] truncatedWebp = new byte[]{'R', 'I', 'F', 'F', 100, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' ', 0, 0, 0, 0};
        assertThatThrownBy(() -> extractor.extractPages("corrupt.webp", truncatedWebp))
                .isInstanceOf(DocumentExtractionException.class)
                .satisfies(ex -> assertThat(((DocumentExtractionException) ex).getFailureStatus())
                        .isEqualTo(IngestionStatus.FAILED_CORRUPTED));
    }

    @Test
    @DisplayName("Phase 1.2: Pure-script entity sanitizer strips hybrid Indic blends while preserving dual-script English+Indic")
    void okfIndexerStripsMixedIndicScriptBlends() throws Exception {
        String llmJson = """
                {
                  "executiveGist": "Regional appeal order.",
                  "keyEntities": [
                    "ಬಸವರಾಜ ಪಾಟೀಲ್ (Basavaraj Patil)",
                    "ಚೆನ್ನೈ உயர் நீதிமன்றம்",
                    "Hon'ble High Court of Karnataka"
                  ],
                  "importantDates": ["14/12/2025"],
                  "monetaryAmounts": ["Rs. 1,50,000"],
                  "topicPagePins": {"appeal_order": [1]},
                  "chronologyOfEvents": ["14/12/2025: Appeal filed"],
                  "keyPartiesAndRoles": ["ಬಸವರಾಜ ಪಾಟೀಲ್ — ಅರ್ಜಿದಾರರು"],
                  "financialAndReliefFigures": ["Rs. 1,50,000"],
                  "extractedFacts": {
                    "domain": "NI_ACT",
                    "claimantName": null,
                    "oppositeParties": [],
                    "estimatedFinancialLoss": null,
                    "location": "Bengaluru"
                  }
                }
                """;

        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ArgumentCaptor<String> systemPromptCaptor = ArgumentCaptor.forClass(String.class);
        when(chatClient.prompt().system(systemPromptCaptor.capture()).user(anyString()).call().content())
                .thenReturn(llmJson);

        OpenAiDocumentOkfIndexer indexer = new OpenAiDocumentOkfIndexer(chatClient, new ObjectMapper());
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, "Regional appeal text.", ExtractedPage.SOURCE_VISION_LLM, false)
        );

        DocumentOkfIndexer.IndexingOutput out = indexer.indexDocument("regional.pdf", DocumentType.IMPUGNED_ORDER, pages);

        assertThat(out.manifest().keyEntities()).containsExactly(
                "ಬಸವರಾಜ ಪಾಟೀಲ್ (Basavaraj Patil)",
                "உயர் நீதிமன்றம்",
                "Hon'ble High Court of Karnataka"
        );
        assertThat(out.extractedFacts().domain()).isEqualTo(com.app.refirm.triage.domain.LegalDomain.BANKING);
        assertThat(out.extractedFacts().oppositeParties()).isEmpty();
        assertThat(systemPromptCaptor.getValue())
                .contains("PURE-SCRIPT ENTITY RULE")
                .contains("STANDALONE NON-DISPUTE DOCUMENTS");
        assertThat(SpringAiVisionPageOcrService.VISION_OCR_SYSTEM_PROMPT)
                .contains("STRICTLY AND ONLY when original printed or typed text is visibly crossed out");
    }

    @Test
    @DisplayName("Phase 2: SpringAiVisionPageOcrService defaults to gemini-4-hydrogen with low reasoning effort and configurable concurrency")
    void gemini4HydrogenReasoningEffortAndConcurrencyWiring() {
        ChatClient visionChatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ArgumentCaptor<org.springframework.ai.chat.prompt.ChatOptions> optionsCaptor =
                ArgumentCaptor.forClass(org.springframework.ai.chat.prompt.ChatOptions.class);

        when(visionChatClient.prompt()
                .options(optionsCaptor.capture())
                .system(anyString())
                .user(any(java.util.function.Consumer.class))
                .call()
                .content())
                .thenReturn("O.S. No. 918 / 2025 verbatim transcription");

        SpringAiVisionPageOcrService service = new SpringAiVisionPageOcrService(visionChatClient, "real-key-test");
        assertThat(service.getProviderModelName()).isEqualTo("gemini-4-hydrogen");
        assertThat(service.getReasoningEffort()).isEqualTo("low");

        PageOcrProvider.OcrTranscriptionResult res = service.transcribePageWithResult(
                1, new byte[]{1, 2, 3}, "image/png", PageOcrProvider.OcrResolutionHint.STANDARD
        );
        assertThat(res.text()).contains("918 / 2025");

        org.springframework.ai.openai.OpenAiChatOptions captured =
                (org.springframework.ai.openai.OpenAiChatOptions) optionsCaptor.getValue();
        assertThat(captured.getReasoningEffort()).isEqualTo("low");
        assertThat(captured.getTemperature()).isEqualTo(0.0);
        assertThat(captured.getMaxTokens()).isEqualTo(6144);

        // Configurable concurrency constructor (e.g. Free Tier = 2)
        PdfBoxDocumentPageExtractor throttledExtractor = new PdfBoxDocumentPageExtractor(
                qualityGate, service, 78_643_200L, 500, 220f, 20_000_000L, 0.0015, 2
        );
        assertThat(throttledExtractor).isNotNull();
    }

    // ─── TEST HELPERS ───

    private byte[] createEncryptedPdf(String password) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 12);
                cs.newLineAtOffset(50, 750);
                cs.showText("Confidential Bank Statement");
                cs.endText();
            }
            AccessPermission ap = new AccessPermission();
            StandardProtectionPolicy spp = new StandardProtectionPolicy(password, password, ap);
            doc.protect(spp);
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                doc.save(baos);
                return baos.toByteArray();
            }
        }
    }

    private byte[] createInkyScannedPdf(String label) throws IOException {
        BufferedImage img = new BufferedImage(800, 1000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 800, 1000);
        g.setColor(Color.BLACK);
        g.setFont(new Font("SansSerif", Font.BOLD, 28));
        g.drawString(label, 80, 200);
        g.fillRect(80, 260, 600, 20);
        g.fillRect(80, 320, 500, 20);
        g.dispose();

        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDImageXObject pdImg = LosslessFactory.createFromImage(doc, img);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(pdImg, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                doc.save(baos);
                return baos.toByteArray();
            }
        }
    }

    private byte[] create200PageDigitalPdf() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            for (int p = 1; p <= 200; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(PDType1Font.HELVETICA, 11);
                    cs.newLineAtOffset(50, 750);
                    cs.showText("HIGH COURT EVIDENCE BUNDLE PAGE " + p + " — Contract dispute between Party A and Party B.");
                    cs.endText();
                }
            }
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                doc.save(baos);
                return baos.toByteArray();
            }
        }
    }

    private byte[] createJpegWithExifOrientation(int w, int h, int orientation) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);
        g.fillRect(10, 10, 40, 20);
        g.dispose();

        ByteArrayOutputStream rawJpeg = new ByteArrayOutputStream();
        ImageIO.write(img, "JPEG", rawJpeg);
        byte[] jpeg = rawJpeg.toByteArray();

        // Build minimal little-endian TIFF APP1 Exif segment with Orientation tag (0x0112)
        byte[] app1Payload = new byte[]{
                'E', 'x', 'i', 'f', 0, 0,
                'I', 'I', 42, 0, 8, 0, 0, 0,
                1, 0,
                0x12, 0x01, 3, 0, 1, 0, 0, 0, (byte) orientation, 0, 0, 0,
                0, 0, 0, 0
        };
        int segLen = app1Payload.length + 2;

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2); // SOI FF D8
        out.write(0xFF);
        out.write(0xE1);
        out.write((segLen >> 8) & 0xFF);
        out.write(segLen & 0xFF);
        out.write(app1Payload);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }
}
