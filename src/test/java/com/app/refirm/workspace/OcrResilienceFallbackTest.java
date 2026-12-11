package com.app.refirm.workspace;

import com.app.refirm.core.exception.GlobalExceptionHandler;
import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.controller.WorkspaceController;
import com.app.refirm.workspace.domain.*;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.ingestion.*;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.StorageObjectDeleter;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpServerErrorException;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OcrResilienceFallbackTest {

    private final OcrQualityGate qualityGate = new OcrQualityGate();

    @Test
    @DisplayName("Primary 503 automatically fails over to fallback model, marks READY, and records telemetry")
    void primary503FailsOverToFallbackAndRecordsTelemetry() throws Exception {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_1";
        LegalWorkspace ws = createWorkspace(wsId, userId);

        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatClient mockChat = buildRoutedVisionClient(model -> {
            if ("gemini-4-hydrogen".equals(model)) {
                primaryCalls.incrementAndGet();
                throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "High demand");
            }
            if ("gemini-3.5-flash-lite".equals(model)) {
                fallbackCalls.incrementAndGet();
                return "IN THE HIGH COURT OF KARNATAKA AT BENGALURU — W.P. No. 18422 / 2025 dated 14.11.2025 Rs. 12,50,000/-";
            }
            throw new IllegalStateException("Unexpected model: " + model);
        });

        SpringAiVisionPageOcrService vision = new SpringAiVisionPageOcrService(
                mockChat, "paid-key",
                "gemini-4-hydrogen", "gemini-3.5-flash-lite",
                0.0, 6144, "low",
                2, 2, 60
        );

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(wsRepo.save(any())).thenAnswer(returnsFirstArg());
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.save(any())).thenAnswer(returnsFirstArg());
        when(pageRepo.saveAll(any())).thenAnswer(inv -> {
            List<com.app.refirm.workspace.entity.WorkspaceDocumentPage> out = new ArrayList<>();
            ((Iterable<com.app.refirm.workspace.entity.WorkspaceDocumentPage>) inv.getArgument(0)).forEach(out::add);
            return out;
        });
        when(indexer.indexDocument(anyString(), any(), any())).thenReturn(
                new DocumentOkfIndexer.IndexingOutput(DocumentOkfManifest.empty(), null, null, null)
        );

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, vision);
        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                extractor, qualityGate, indexer, null, null, null, null, vision, null
        );

        byte[] scannedPdf = createInkyScannedPdf(1, "Notice page");
        WorkspaceDocument doc = orchestrator.ingestDocument(wsId, userId, "scanned_notice.pdf", DocumentType.LEGAL_NOTICE, scannedPdf);

        assertThat(doc.getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(fallbackCalls.get()).isEqualTo(1);
        assertThat(doc.getIngestionTelemetry()).isNotNull();
        assertThat(doc.getIngestionTelemetry().actualModelsUsed()).containsExactly("gemini-3.5-flash-lite");
        assertThat(doc.getIngestionTelemetry().fallbackCount()).isEqualTo(1);
        assertThat(doc.getIngestionTelemetry().usedFallbackOcr()).isTrue();
    }

    @Test
    @DisplayName("Circuit cooldown skips primary completely on Page 2 after Page 1 trips cooldown")
    void circuitCooldownSkipsPrimaryAcrossSubsequentPages() {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatClient mockChat = buildRoutedVisionClient(model -> {
            if ("gemini-4-hydrogen".equals(model)) {
                primaryCalls.incrementAndGet();
                throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "Overloaded");
            }
            fallbackCalls.incrementAndGet();
            return "Verified Legal Page Content Rs. 5,00,000 dated 01.02.2026 Order No. 402/2026";
        });

        SpringAiVisionPageOcrService vision = new SpringAiVisionPageOcrService(
                mockChat, "paid-key",
                "gemini-4-hydrogen", "gemini-3.5-flash-lite",
                0.0, 6144, "low",
                2, 2, 60
        );

        PageOcrProvider.OcrTranscriptionResult page1 = vision.transcribePageWithResult(
                1, new byte[]{1, 2, 3}, "image/png", PageOcrProvider.OcrResolutionHint.STANDARD
        );
        assertThat(page1.modelUsed()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(page1.usedFallback()).isTrue();
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(fallbackCalls.get()).isEqualTo(1);

        PageOcrProvider.OcrTranscriptionResult page2 = vision.transcribePageWithResult(
                2, new byte[]{4, 5, 6}, "image/png", PageOcrProvider.OcrResolutionHint.STANDARD
        );
        assertThat(page2.modelUsed()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(page2.usedFallback()).isTrue();
        // Zero additional calls to primary while cooldown active
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(fallbackCalls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Total outage (all models 503) on scanned PDF writes 0 DB rows, preserves cache/ledger, and cleans orphan R2 blob")
    void totalOutageOnScannedDocPersistsZeroDbRowsAndCleansOrphanBlob() throws Exception {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_2";
        LegalWorkspace ws = createWorkspace(wsId, userId);

        ChatClient always503 = buildRoutedVisionClient(model -> {
            throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "All models unavailable");
        });
        SpringAiVisionPageOcrService vision = new SpringAiVisionPageOcrService(
                always503, "paid-key",
                "gemini-4-hydrogen", "gemini-3.5-flash-lite",
                0.0, 6144, "low",
                2, 1, 60
        );

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);
        StorageObjectDeleter blobDeleter = mock(StorageObjectDeleter.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.countByStorageObjectKey("r2/temp/orphan-blob.pdf")).thenReturn(0L);

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, vision);
        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                extractor, qualityGate, indexer, null, null, null, null, vision, blobDeleter
        );

        byte[] scannedPdf = createInkyScannedPdf(1, "Contract scan");
        assertThatThrownBy(() -> orchestrator.ingestDocument(
                wsId, userId, "scanned.pdf", DocumentType.CONTRACT_AGREEMENT, scannedPdf, "r2/temp/orphan-blob.pdf"
        ))
                .isInstanceOf(OcrProviderUnavailableException.class)
                .satisfies(ex -> {
                    OcrProviderUnavailableException outage = (OcrProviderUnavailableException) ex;
                    assertThat(outage.getAttemptedModels()).containsExactly("gemini-4-hydrogen", "gemini-3.5-flash-lite");
                    assertThat(outage.getRetryAfterSeconds()).isEqualTo(60);
                });

        verify(docRepo, never()).save(any());
        verify(pageRepo, never()).saveAll(any());
        verify(wsRepo, never()).save(any());
        verify(indexer, never()).indexDocument(anyString(), any(), any());
        verify(blobDeleter, times(1)).deleteObject("r2/temp/orphan-blob.pdf");
    }

    @Test
    @DisplayName("Total outage on hybrid PDF (digital + scanned pages) aborts cleanly with 0 DB rows saved")
    void totalOutageOnHybridPdfWritesZeroDbRows() throws Exception {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_3";
        LegalWorkspace ws = createWorkspace(wsId, userId);

        ChatClient always503 = buildRoutedVisionClient(model -> {
            throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "All models unavailable");
        });
        SpringAiVisionPageOcrService vision = new SpringAiVisionPageOcrService(
                always503, "paid-key",
                "gemini-4-hydrogen", "gemini-3.5-flash-lite",
                0.0, 6144, "low",
                1, 1, 60
        );

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any())).thenReturn(Optional.empty());

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, vision);
        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                extractor, qualityGate, indexer, null, null, null, null, vision, null
        );

        byte[] hybridPdf = createHybridDigitalPlusScannedPdf();
        assertThatThrownBy(() -> orchestrator.ingestDocument(
                wsId, userId, "hybrid_plaint_and_scan.pdf", DocumentType.LEGAL_NOTICE, hybridPdf
        )).isInstanceOf(OcrProviderUnavailableException.class);

        verify(docRepo, never()).save(any());
        verify(pageRepo, never()).saveAll(any());
        verify(wsRepo, never()).save(any());
        verify(indexer, never()).indexDocument(anyString(), any(), any());
    }

    @Test
    @DisplayName("GlobalExceptionHandler maps OcrProviderUnavailableException on uploadDocument to HTTP 503 + Retry-After + retryable JSON")
    void controllerAndExceptionHandlerReturn503WithRetryAfterHeader() throws Exception {
        UUID wsId = UUID.randomUUID();
        WorkspaceOrchestratorService mockOrchestrator = mock(WorkspaceOrchestratorService.class);
        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);

        when(mockOrchestrator.ingestDocument(eq(wsId), anyString(), eq("scan.pdf"), eq(DocumentType.EVIDENCE_OTHER), any()))
                .thenThrow(new OcrProviderUnavailableException(
                        List.of("gemini-4-hydrogen", "gemini-3.5-flash-lite"),
                        60,
                        "All providers busy"
                ));

        WorkspaceController controller = new WorkspaceController(
                mockOrchestrator, wsRepo, docRepo, new FactReconcilerService()
        );
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        MockMultipartFile file = new MockMultipartFile(
                "file", "scan.pdf", "application/pdf", new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '4'}
        );

        // Controllers resolve the caller strictly from the authenticated principal.
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "advocate_http_test", null, List.of()));
        try {
        mockMvc.perform(multipart("/api/v1.0/workspaces/" + wsId + "/documents")
                        .file(file)
                        .param("documentType", "EVIDENCE_OTHER")
                        .header("X-User-Id", "advocate_http_test"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.error").value("OCR_PROVIDER_UNAVAILABLE"))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.retryAfterSeconds").value(60))
                .andExpect(jsonPath("$.message").value(
                        "Document scanning service is temporarily experiencing high demand. "
                                + "Your file was not saved—please wait a moment and try uploading again."));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("Blurry Scan Boundary: HTTP 200 returning [ILLEGIBLE] persists FAILED_LOW_QUALITY and does not throw OcrProviderUnavailableException")
    void http200IllegibleStillPersistsFailedLowQualityWithoutOutageException() throws Exception {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_blurry";
        LegalWorkspace ws = createWorkspace(wsId, userId);

        ChatClient returnsIllegible = buildRoutedVisionClient(model -> "[ILLEGIBLE]");
        SpringAiVisionPageOcrService vision = new SpringAiVisionPageOcrService(
                returnsIllegible, "paid-key",
                "gemini-4-hydrogen", "gemini-3.5-flash-lite",
                0.0, 6144, "low",
                2, 2, 60
        );

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
                any(), any(), any())).thenReturn(Optional.empty());
        when(docRepo.save(any())).thenAnswer(returnsFirstArg());

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, vision);
        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                extractor, qualityGate, indexer, null, null, null, null, vision, null
        );

        byte[] scannedPdf = createInkyScannedPdf(1, "Blurry photo");
        WorkspaceDocument doc = orchestrator.ingestDocument(wsId, userId, "blurry.pdf", DocumentType.EVIDENCE_OTHER, scannedPdf);

        assertThat(doc.getIngestionStatus()).isEqualTo(IngestionStatus.FAILED_LOW_QUALITY);
        verify(docRepo, times(1)).save(any());
        verify(indexer, never()).indexDocument(anyString(), any(), any());
    }

    @Test
    @DisplayName("Spring AI NonTransientAiException wrapping 429 RESOURCE_EXHAUSTED fails over & trips cooldown, while 401 aborts without failover")
    void nonTransientAiExceptionWith429FailsOverWhile401AbortsImmediately() {
        NonTransientAiException ex429 = new NonTransientAiException(
                "429 - [{\"error\":{\"code\":429,\"message\":\"You exceeded your current quota\",\"status\":\"RESOURCE_EXHAUSTED\"}}]");
        NonTransientAiException ex401 = new NonTransientAiException("401 - Unauthorized API key");

        assertThat(SpringAiVisionPageOcrService.isTransientFailure(ex429)).isTrue();
        assertThat(SpringAiVisionPageOcrService.isNonTransientClientError(ex429)).isFalse();
        assertThat(SpringAiVisionPageOcrService.isNonTransientClientError(ex401)).isTrue();
        assertThat(SpringAiVisionPageOcrService.isTransientFailure(ex401)).isFalse();

        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();
        ChatClient mockChat = buildRoutedVisionClient(model -> {
            if ("gemini-4-hydrogen".equals(model)) {
                primaryCalls.incrementAndGet();
                throw ex429;
            }
            if ("gemini-3.5-flash-lite".equals(model)) {
                fallbackCalls.incrementAndGet();
                return "IN THE HIGH COURT — Transcribed cleanly after 429 failover";
            }
            throw new IllegalStateException("Unexpected model: " + model);
        });

        SpringAiVisionPageOcrService vision = new SpringAiVisionPageOcrService(
                mockChat, "paid-key",
                "gemini-4-hydrogen", "gemini-3.5-flash-lite",
                0.0, 6144, "low",
                2, 2, 60
        );

        byte[] dummyImage = new byte[]{1, 2, 3, 4};
        PageOcrProvider.OcrTranscriptionResult page1 = vision.transcribePageWithResult(
                1, dummyImage, "image/png", PageOcrProvider.OcrResolutionHint.STANDARD);
        PageOcrProvider.OcrTranscriptionResult page2 = vision.transcribePageWithResult(
                2, dummyImage, "image/png", PageOcrProvider.OcrResolutionHint.STANDARD);

        assertThat(page1.usedFallback()).isTrue();
        assertThat(page1.modelUsed()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(page2.usedFallback()).isTrue();
        assertThat(page2.modelUsed()).isEqualTo("gemini-3.5-flash-lite");
        // Page 1 exhausts primaryMaxAttempts=2 then trips cooldown; Page 2 skips primary immediately
        assertThat(primaryCalls.get()).isEqualTo(2);
        assertThat(fallbackCalls.get()).isEqualTo(2);
        assertThat(vision.isInCooldown("gemini-4-hydrogen")).isTrue();
    }

    // ─── TEST HELPERS ───

    @FunctionalInterface
    interface ModelHandler {
        String handle(String modelName);
    }

    private ChatClient buildRoutedVisionClient(ModelHandler handler) {
        ChatClient chatClient = mock(ChatClient.class);
        when(chatClient.prompt()).thenAnswer(promptInv -> {
            ChatClient.ChatClientRequestSpec requestSpec = mock(ChatClient.ChatClientRequestSpec.class);
            ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
            final String[] selectedModel = {"gemini-4-hydrogen"};

            when(requestSpec.options(any(ChatOptions.class))).thenAnswer(optInv -> {
                ChatOptions opts = optInv.getArgument(0);
                if (opts instanceof OpenAiChatOptions oai && oai.getModel() != null) {
                    selectedModel[0] = oai.getModel();
                }
                return requestSpec;
            });
            when(requestSpec.system(anyString())).thenReturn(requestSpec);
            when(requestSpec.user(any(Consumer.class))).thenReturn(requestSpec);
            when(requestSpec.call()).thenReturn(callSpec);
            when(callSpec.content()).thenAnswer(cInv -> handler.handle(selectedModel[0]));
            return requestSpec;
        });
        return chatClient;
    }

    private LegalWorkspace createWorkspace(UUID wsId, String userId) {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setMode(WorkspaceMode.CASE_PROJECT);
        ws.setFactLedger(CaseFactLedger.empty());
        return ws;
    }

    private byte[] createInkyScannedPdf(int pages, String label) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            for (int p = 0; p < pages; p++) {
                BufferedImage img = new BufferedImage(800, 1000, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = img.createGraphics();
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, 800, 1000);
                g.setColor(Color.BLACK);
                g.setFont(new Font("SansSerif", Font.BOLD, 28));
                g.drawString(label + " " + (p + 1), 80, 200);
                g.fillRect(80, 260, 600, 20);
                g.dispose();

                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                PDImageXObject pdImg = LosslessFactory.createFromImage(doc, img);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.drawImage(pdImg, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
                }
            }
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                doc.save(baos);
                return baos.toByteArray();
            }
        }
    }

    private byte[] createHybridDigitalPlusScannedPdf() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            // Page 1: clean digital text (PDFBox passes cleanly)
            PDPage page1 = new PDPage(PDRectangle.A4);
            doc.addPage(page1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page1)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 12);
                cs.newLineAtOffset(50, 750);
                cs.showText("PLAINT BEFORE THE HON'BLE CIVIL COURT: Digital Page 1 explaining full facts, parties, and prayer.");
                cs.newLineAtOffset(0, -20);
                cs.showText("Suit for recovery of Rs. 8,50,000/- arising out of commercial supply agreement dated 15.05.2025.");
                cs.endText();
            }

            // Page 2: inky scanned page requiring Vision OCR
            BufferedImage img = new BufferedImage(800, 1000, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 800, 1000);
            g.setColor(Color.BLACK);
            g.fillRect(80, 260, 600, 40);
            g.dispose();

            PDPage page2 = new PDPage(PDRectangle.A4);
            doc.addPage(page2);
            PDImageXObject pdImg = LosslessFactory.createFromImage(doc, img);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page2)) {
                cs.drawImage(pdImg, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }

            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                doc.save(baos);
                return baos.toByteArray();
            }
        }
    }
}
