package com.app.refirm.workspace.ingestion;

import com.app.refirm.core.config.AiConfig;
import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.domain.*;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.CaseDocumentOkfRetriever;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Read-only diagnostic runner executing the 9 v2 edge-case fixtures through the real
 * {@link PdfBoxDocumentPageExtractor}, {@link OcrQualityGate}, {@link SpringAiVisionPageOcrService},
 * {@link OpenAiDocumentOkfIndexer}, {@link WorkspaceOrchestratorService}, and {@link CaseDocumentOkfRetriever}.
 * <p>
 * Run with:
 * {@code .\mvnw.cmd test "-Dtest=EdgeCaseDiagnosticRunnerTest" "-DrunEdgeCaseDiagnosticV2=true"}
 */
@EnabledIfSystemProperty(named = "runEdgeCaseDiagnosticV2", matches = "true")
class EdgeCaseDiagnosticRunnerTest {

    private static final String DEFAULT_FIXTURES_DIR =
            "C:\\Users\\yatha\\.gemini\\antigravity\\brain\\f204d44e-4e7e-4bb2-b2e1-335b717f6ace\\scratch\\v2_fixtures";
    private static final String DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai";
    private static final String DEFAULT_GEMINI_MODEL = "gemini-4-hydrogen";
    private static final String DEFAULT_REASONING_EFFORT = "low";
    private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com";
    private static final String DEFAULT_EXTRACTION_MODEL = "gpt-6-luna";

    private static final List<FixtureSpec> FIXTURES = List.of(
            new FixtureSpec("06a_corrupted_truncated_eof.pdf", DocumentType.EVIDENCE_OTHER),
            new FixtureSpec("06b_password_protected_bank_statement.pdf", DocumentType.EVIDENCE_OTHER),
            new FixtureSpec("06c_zero_byte_empty.pdf", DocumentType.EVIDENCE_OTHER),
            new FixtureSpec("06d_mixed_with_blank_pages.pdf", DocumentType.IMPUGNED_ORDER),
            new FixtureSpec("07_handwritten_annotations_court_summons.pdf", DocumentType.LEGAL_NOTICE),
            new FixtureSpec("08_low_contrast_thermal_india_post_and_passbook.pdf", DocumentType.INVOICE_RECEIPT),
            new FixtureSpec("09_mixed_orientation_0_90_180_deg.pdf", DocumentType.LEGAL_NOTICE),
            new FixtureSpec("10_strikethrough_redacted_amended_agreement.pdf", DocumentType.CONTRACT_AGREEMENT),
            new FixtureSpec("11_regional_kannada_tamil_marathi_english_codemix.pdf", DocumentType.IMPUGNED_ORDER)
    );

    @Test
    @DisplayName("Read-only diagnostic run of 9 v2 edge-case fixtures")
    void runEdgeCaseDiagnosticV2() throws Exception {
        Map<String, String> env = loadDotEnv();
        Properties appProps = loadApplicationProperties();

        String geminiApiKey = firstNonBlank(env.get("GEMINI_API_KEY"), System.getenv("GEMINI_API_KEY"));
        assumeTrue(
                geminiApiKey != null && !geminiApiKey.isBlank() && !"your_copied_aq_key_here".equalsIgnoreCase(geminiApiKey.trim()),
                "GEMINI_API_KEY is missing in .env"
        );
        String openAiApiKey = firstNonBlank(env.get("EMBEDDING_KEY"), System.getenv("EMBEDDING_KEY"));
        assumeTrue(openAiApiKey != null && !openAiApiKey.isBlank(), "EMBEDDING_KEY is missing in .env");

        String geminiBaseUrl = resolveProp(appProps, "app.ai.gemini.base-url", DEFAULT_GEMINI_BASE_URL, env);
        String geminiVisionModel = resolveProp(appProps, "app.ai.gemini.vision-model", DEFAULT_GEMINI_MODEL, env);
        String reasoningEffort = resolveProp(appProps, "app.ai.gemini.ocr-reasoning-effort", DEFAULT_REASONING_EFFORT, env);
        int maxConcurrentOcr = Integer.parseInt(resolveProp(appProps, "refirm.ingestion.max-concurrent-ocr", "5", env));
        String openAiBaseUrl = resolveProp(appProps, "spring.ai.openai.chat.base-url", DEFAULT_OPENAI_BASE_URL, env);
        String extractionModel = resolveProp(appProps, "refirm.ai.models.extraction", DEFAULT_EXTRACTION_MODEL, env);

        Path fixturesDir = Paths.get(System.getProperty("v2FixturesDir", DEFAULT_FIXTURES_DIR));
        assertThat(Files.isDirectory(fixturesDir))
                .as("Fixtures dir must exist: %s", fixturesDir)
                .isTrue();

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .enable(SerializationFeature.INDENT_OUTPUT)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        Path assertionsPath = fixturesDir.resolve("expected_assertions_v2.json");
        JsonNode assertionsRoot = mapper.readTree(Files.readString(assertionsPath, StandardCharsets.UTF_8));
        JsonNode expectedFixtures = assertionsRoot.path("fixtures");

        AiConfig aiConfig = new AiConfig();
        ChatClient visionChatClient = aiConfig.visionChatClient(geminiApiKey, geminiBaseUrl, geminiVisionModel);
        SpringAiVisionPageOcrService realVisionOcr = new SpringAiVisionPageOcrService(
                visionChatClient, geminiApiKey, geminiVisionModel, 6144, reasoningEffort, 2
        );
        assertThat(realVisionOcr.isAvailable()).isTrue();

        ChatClient extractionChatClient = buildExtractionChatClient(openAiBaseUrl, openAiApiKey, extractionModel);
        OpenAiDocumentOkfIndexer realOkfIndexer = new OpenAiDocumentOkfIndexer(extractionChatClient, new ObjectMapper());
        OcrQualityGate realQualityGate = new OcrQualityGate();
        FactReconcilerService realFactReconciler = new FactReconcilerService();

        StringBuilder textReport = new StringBuilder();
        textReport.append("================================================================================\n");
        textReport.append("REFIRM EDGE CASE DIAGNOSTIC BENCHMARK V2 (READ-ONLY)\n");
        textReport.append("Fixtures Dir   : ").append(fixturesDir).append("\n");
        textReport.append("Vision Model   : ").append(geminiVisionModel).append("\n");
        textReport.append("Indexing Model : ").append(extractionModel).append("\n");
        textReport.append("================================================================================\n\n");

        List<Map<String, Object>> jsonResults = new ArrayList<>();

        for (FixtureSpec spec : FIXTURES) {
            Path filePath = fixturesDir.resolve(spec.fileName());
            assertThat(Files.isRegularFile(filePath)).as("Missing fixture: %s", filePath).isTrue();
            byte[] bytes = Files.readAllBytes(filePath);
            String sha256 = sha256Hex(bytes);

            JsonNode expectedNode = expectedFixtures.path(spec.fileName());
            String expectedSha = expectedNode.path("sha256").asText("");
            long expectedSize = expectedNode.has("size_bytes") ? expectedNode.get("size_bytes").asLong(-1) : -1;

            // Step 1: Checksum & size verification
            boolean shaMatches = sha256.equalsIgnoreCase(expectedSha);
            boolean sizeMatches = expectedSize < 0 || bytes.length == expectedSize;

            // Step 2a: Direct PDFBox load probe to observe exact low-level exception (read-only)
            String pdfBoxLoadProbe = probePdfBoxLoad(bytes);

            // Step 2b: Spy wrappers to capture per-Vision-call telemetry & raw ExtractedPage list
            List<Map<String, Object>> visionCalls = new ArrayList<>();
            PageOcrProvider recordingVisionProvider = new PageOcrProvider() {
                @Override
                public boolean isAvailable() {
                    return realVisionOcr.isAvailable();
                }

                @Override
                public String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType) {
                    return transcribePageWithResult(pageNumber, imageBytes, mimeType, OcrResolutionHint.STANDARD).text();
                }

                @Override
                public OcrTranscriptionResult transcribePageWithResult(
                        int pageNumber, byte[] imageBytes, String mimeType, OcrResolutionHint hint
                ) {
                    long startNs = System.nanoTime();
                    OcrTranscriptionResult res = realVisionOcr.transcribePageWithResult(pageNumber, imageBytes, mimeType, hint);
                    long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                    Map<String, Object> call = new LinkedHashMap<>();
                    call.put("pageNumber", pageNumber);
                    call.put("mimeType", mimeType);
                    call.put("hint", hint != null ? hint.name() : "STANDARD");
                    call.put("imageBytes", imageBytes != null ? imageBytes.length : 0);
                    call.put("retryCount", res.retryCount());
                    call.put("elapsedMs", elapsedMs);
                    call.put("rawOutput", res.text());
                    visionCalls.add(call);
                    return res;
                }

                @Override
                public String getProviderModelName() {
                    return realVisionOcr.getProviderModelName();
                }
            };

            PdfBoxDocumentPageExtractor realExtractor = new PdfBoxDocumentPageExtractor(
                    realQualityGate, recordingVisionProvider,
                    PdfBoxDocumentPageExtractor.DEFAULT_MAX_FILE_SIZE_BYTES,
                    PdfBoxDocumentPageExtractor.DEFAULT_MAX_PAGE_COUNT,
                    PdfBoxDocumentPageExtractor.DEFAULT_OCR_RENDER_DPI,
                    ImagePreprocessor.DEFAULT_MAX_RENDER_PIXELS,
                    OcrQualityGate.CONTENT_INK_DENSITY_THRESHOLD,
                    maxConcurrentOcr
            );

            AtomicReference<List<ExtractedPage>> capturedExtractedPages = new AtomicReference<>(List.of());
            AtomicReference<Long> extractElapsedMs = new AtomicReference<>(0L);
            DocumentPageExtractor recordingExtractor = (fn, fb) -> {
                long s = System.nanoTime();
                List<ExtractedPage> pages = realExtractor.extractPages(fn, fb);
                extractElapsedMs.set((System.nanoTime() - s) / 1_000_000L);
                capturedExtractedPages.set(pages);
                return pages;
            };

            AtomicReference<OcrQualityGate.QualityCheckResult> capturedQualityResult = new AtomicReference<>();
            OcrQualityGate recordingQualityGate = new OcrQualityGate() {
                @Override
                public QualityCheckResult evaluate(List<ExtractedPage> pages) {
                    QualityCheckResult res = super.evaluate(pages);
                    capturedQualityResult.set(res);
                    return res;
                }
            };

            AtomicReference<DocumentOkfIndexer.IndexingOutput> capturedIndexingOutput = new AtomicReference<>();
            AtomicReference<Long> indexElapsedMs = new AtomicReference<>(0L);
            DocumentOkfIndexer recordingIndexer = (fn, dt, pages) -> {
                long s = System.nanoTime();
                DocumentOkfIndexer.IndexingOutput out = realOkfIndexer.indexDocument(fn, dt, pages);
                indexElapsedMs.set((System.nanoTime() - s) / 1_000_000L);
                capturedIndexingOutput.set(out);
                return out;
            };

            // Mocked persistence repos for WorkspaceOrchestratorService
            LegalWorkspaceRepository workspaceRepo = Mockito.mock(LegalWorkspaceRepository.class);
            WorkspaceDocumentRepository docRepo = Mockito.mock(WorkspaceDocumentRepository.class);
            WorkspaceDocumentPageRepository pageRepo = Mockito.mock(WorkspaceDocumentPageRepository.class);
            TriagePipelineOrchestrator triageOrchestrator = Mockito.mock(TriagePipelineOrchestrator.class);

            UUID wsId = UUID.randomUUID();
            String userId = "benchmark_hydrogen_v2_" + System.currentTimeMillis();
            LegalWorkspace workspace = new LegalWorkspace();
            workspace.setWorkspaceId(wsId);
            workspace.setClerkUserId(userId);
            workspace.setMode(WorkspaceMode.CASE_PROJECT);
            workspace.setFactLedger(CaseFactLedger.empty());

            when(workspaceRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(workspace));
            when(workspaceRepo.save(any(LegalWorkspace.class))).thenAnswer(returnsFirstArg());
            when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(anyString(), anyString(), any()))
                    .thenReturn(Optional.empty());
            when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(returnsFirstArg());

            List<WorkspaceDocumentPage> savedPageEntities = new ArrayList<>();
            when(pageRepo.saveAll(any())).thenAnswer(inv -> {
                Iterable<WorkspaceDocumentPage> iter = inv.getArgument(0);
                iter.forEach(savedPageEntities::add);
                return savedPageEntities;
            });

            WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                    workspaceRepo,
                    docRepo,
                    pageRepo,
                    realFactReconciler,
                    triageOrchestrator,
                    recordingExtractor,
                    recordingQualityGate,
                    recordingIndexer
            );

            long totalStartNs = System.nanoTime();
            WorkspaceDocument ingestedDoc = null;
            Throwable unhandledException = null;
            try {
                ingestedDoc = orchestrator.ingestDocument(wsId, userId, spec.fileName(), spec.documentType(), bytes);
            } catch (Throwable t) {
                unhandledException = t;
            }
            long totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L;

            // Collect per-page PDFBox single-page quality gate verdict (without calling Vision again)
            List<Map<String, Object>> pageDiagnostics = new ArrayList<>();
            List<ExtractedPage> rawPages = capturedExtractedPages.get();
            for (ExtractedPage ep : rawPages) {
                Map<String, Object> pd = new LinkedHashMap<>();
                pd.put("pageNumber", ep.pageNumber());
                pd.put("extractionSource", ep.extractionSource());
                pd.put("illegible", ep.illegible());
                pd.put("rawTextLength", ep.rawText() != null ? ep.rawText().length() : 0);
                pd.put("rawText", ep.rawText());
                pageDiagnostics.add(pd);
            }

            // Retriever check for fixture 11
            Map<String, Object> retrieverDiagnostics = null;
            if ("11_regional_kannada_tamil_marathi_english_codemix.pdf".equals(spec.fileName()) && ingestedDoc != null) {
                retrieverDiagnostics = testRetrieverOnFixture11(ingestedDoc, savedPageEntities, wsId, userId);
            }

            Map<String, Object> record = new LinkedHashMap<>();
            record.put("fileName", spec.fileName());
            record.put("documentType", spec.documentType().name());
            record.put("sizeBytes", bytes.length);
            record.put("sha256", sha256);
            record.put("expectedSha256", expectedSha);
            record.put("shaMatches", shaMatches);
            record.put("sizeMatches", sizeMatches);
            record.put("pdfBoxLoadProbe", pdfBoxLoadProbe);
            record.put("totalElapsedMs", totalMs);
            record.put("extractElapsedMs", extractElapsedMs.get());
            record.put("indexElapsedMs", indexElapsedMs.get());
            record.put("visionCallCount", visionCalls.size());
            record.put("visionCalls", visionCalls);
            record.put("unhandledException", unhandledException != null
                    ? unhandledException.getClass().getName() + ": " + unhandledException.getMessage()
                    : null);
            if (ingestedDoc != null) {
                record.put("ingestionStatus", ingestedDoc.getIngestionStatus().name());
                record.put("failureReason", ingestedDoc.getFailureReason());
                record.put("totalPages", ingestedDoc.getTotalPages());
                record.put("processedPages", ingestedDoc.getProcessedPages());
                record.put("includedInCaseContext", ingestedDoc.isIncludedInCaseContext());
                record.put("ingestionTelemetry", ingestedDoc.getIngestionTelemetry());
                record.put("okfManifest", ingestedDoc.getOkfManifest());
                record.put("structuredSummary", ingestedDoc.getStructuredSummary());
            }
            if (capturedQualityResult.get() != null) {
                record.put("qualityGatePassed", capturedQualityResult.get().passed());
                record.put("qualityGateFailureReason", capturedQualityResult.get().failureReason());
            }
            if (capturedIndexingOutput.get() != null) {
                record.put("extractedFacts", capturedIndexingOutput.get().extractedFacts());
                record.put("ruleFacts", capturedIndexingOutput.get().ruleFacts());
            }
            record.put("factLedgerAfterIngest", workspace.getFactLedger());
            record.put("pages", pageDiagnostics);
            if (retrieverDiagnostics != null) {
                record.put("retrieverDiagnostics", retrieverDiagnostics);
            }

            jsonResults.add(record);

            // Append readable text report
            textReport.append("--------------------------------------------------------------------------------\n");
            textReport.append("FILE            : ").append(spec.fileName()).append("\n");
            textReport.append("SIZE / SHA256   : ").append(bytes.length).append(" bytes | ").append(sha256)
                    .append(" (shaMatch=").append(shaMatches).append(", sizeMatch=").append(sizeMatches).append(")\n");
            textReport.append("PDFBOX PROBE    : ").append(pdfBoxLoadProbe).append("\n");
            textReport.append("LATENCY (ms)    : total=").append(totalMs)
                    .append(" (extract=").append(extractElapsedMs.get())
                    .append("ms, index=").append(indexElapsedMs.get()).append("ms)\n");
            textReport.append("VISION CALLS    : ").append(visionCalls.size()).append("\n");
            textReport.append("INGEST STATUS   : ").append(ingestedDoc != null ? ingestedDoc.getIngestionStatus() : "EXCEPTION")
                    .append(" | failureReason=").append(ingestedDoc != null ? ingestedDoc.getFailureReason() : unhandledException)
                    .append("\n");
            if (capturedQualityResult.get() != null) {
                textReport.append("QUALITY GATE    : passed=").append(capturedQualityResult.get().passed())
                        .append(" | reason=").append(capturedQualityResult.get().failureReason()).append("\n");
            }
            for (Map<String, Object> pd : pageDiagnostics) {
                textReport.append(String.format("\n>>> PAGE %s (source=%s, illegible=%s, len=%s):\n%s\n",
                        pd.get("pageNumber"), pd.get("extractionSource"), pd.get("illegible"),
                        pd.get("rawTextLength"), pd.get("rawText")));
            }
            if (ingestedDoc != null && ingestedDoc.getOkfManifest() != null) {
                textReport.append("\n>>> OKF MANIFEST:\n")
                        .append(mapper.writeValueAsString(ingestedDoc.getOkfManifest())).append("\n");
            }
            if (capturedIndexingOutput.get() != null && capturedIndexingOutput.get().extractedFacts() != null) {
                textReport.append("\n>>> EXTRACTED FACTS:\n")
                        .append(mapper.writeValueAsString(capturedIndexingOutput.get().extractedFacts())).append("\n");
            }
            if (retrieverDiagnostics != null) {
                textReport.append("\n>>> RETRIEVER DIAGNOSTICS (FIXTURE 11):\n")
                        .append(mapper.writeValueAsString(retrieverDiagnostics)).append("\n");
            }
            textReport.append("\n");
        }

        Path outDir = Paths.get("target");
        Files.createDirectories(outDir);
        Files.writeString(outDir.resolve("edge-case-diagnostic-v2.txt"), textReport.toString(), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("edge-case-diagnostic-v2.json"), mapper.writeValueAsString(jsonResults), StandardCharsets.UTF_8);
    }

    private Map<String, Object> testRetrieverOnFixture11(
            WorkspaceDocument ingestedDoc,
            List<WorkspaceDocumentPage> savedPages,
            UUID wsId,
            String userId
    ) {
        if (ingestedDoc.getDocumentId() == null) {
            ingestedDoc.setDocumentId(UUID.randomUUID());
        }
        for (WorkspaceDocumentPage p : savedPages) {
            p.setDocumentId(ingestedDoc.getDocumentId());
            if (p.getPageId() == null) {
                p.setPageId(UUID.randomUUID());
            }
        }

        WorkspaceDocumentRepository docRepo = Mockito.mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = Mockito.mock(WorkspaceDocumentPageRepository.class);

        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(wsId, userId))
                .thenReturn(List.of(ingestedDoc));

        when(pageRepo.findTop10ByWorkspaceIdAndDocumentIdInAndPageMarkdownContainingIgnoreCaseOrderByPageNumberAsc(
                eq(wsId), anyCollection(), anyString()
        )).thenAnswer(inv -> {
            String keyword = inv.getArgument(2);
            String lower = keyword.toLowerCase(Locale.ROOT);
            return savedPages.stream()
                    .filter(p -> p.getPageMarkdown() != null && p.getPageMarkdown().toLowerCase(Locale.ROOT).contains(lower))
                    .limit(10)
                    .toList();
        });

        when(pageRepo.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(eq(ingestedDoc.getDocumentId()), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<Integer> nums = inv.getArgument(1);
                    return savedPages.stream()
                            .filter(p -> nums.contains(p.getPageNumber()))
                            .toList();
                });

        CaseDocumentOkfRetriever retriever = new CaseDocumentOkfRetriever(docRepo, pageRepo);

        List<String> queries = List.of(
                "ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ 18422 ಬಸವರಾಜ ಪಾಟೀಲ್",
                "சென்னை உயர் நீதிமன்றம் 4819 84,50,000 வேளச்சேரி",
                "मुंबई उच्च न्यायालय 912 218/A हिंजवडी",
                "ಬಸವರಾಜ ಪಾಟೀಲ್",
                "வேளச்சேரி",
                "हिंजवडी"
        );

        List<Map<String, Object>> queryResults = new ArrayList<>();
        for (String q : queries) {
            List<String> tokens = CaseDocumentOkfRetriever.tokenizeBilingualQuery(q);
            List<WorkspaceDocumentPage> retrieved = retriever.retrievePinnedPages(wsId, userId, q);
            Map<String, Object> qr = new LinkedHashMap<>();
            qr.put("query", q);
            qr.put("expectedRegexTokens", tokens);
            qr.put("retrievedPageNumbers", retrieved.stream().map(WorkspaceDocumentPage::getPageNumber).toList());
            queryResults.add(qr);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("queries", queryResults);
        return result;
    }

    private String probePdfBoxLoad(byte[] bytes) {
        if (bytes == null) return "NULL_BYTES";
        if (bytes.length == 0) return "ZERO_BYTE_INPUT";
        try (PDDocument doc = PDDocument.load(new ByteArrayInputStream(bytes))) {
            return "OK (pages=" + doc.getNumberOfPages() + ", encrypted=" + doc.isEncrypted() + ")";
        } catch (Throwable t) {
            return t.getClass().getName() + ": " + t.getMessage();
        }
    }

    private String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
    }

    private ChatClient buildExtractionChatClient(String baseUrl, String apiKey, String model) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(30));
        requestFactory.setReadTimeout(Duration.ofSeconds(90));

        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .apiKey(apiKey.trim())
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                .build();

        OpenAiChatModel chatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(model)
                        .temperature(1.0)
                        .build())
                .build();

        return ChatClient.builder(chatModel).build();
    }

    private Map<String, String> loadDotEnv() throws IOException {
        Map<String, String> map = new HashMap<>();
        Path envPath = Paths.get(".env");
        if (Files.isRegularFile(envPath)) {
            for (String line : Files.readAllLines(envPath, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                int eq = trimmed.indexOf('=');
                if (eq > 0) {
                    String key = trimmed.substring(0, eq).trim();
                    String val = trimmed.substring(eq + 1).trim();
                    if (!val.isEmpty()) {
                        map.put(key, val);
                    }
                }
            }
        }
        return map;
    }

    private Properties loadApplicationProperties() throws IOException {
        Properties props = new Properties();
        Path propsPath = Paths.get("src/main/resources/application.properties");
        if (Files.isRegularFile(propsPath)) {
            try (InputStream is = Files.newInputStream(propsPath)) {
                props.load(is);
            }
        }
        return props;
    }

    private String resolveProp(Properties props, String key, String fallback, Map<String, String> env) {
        String val = props.getProperty(key);
        if (val == null || val.isBlank()) return fallback;
        val = val.trim();
        if (val.startsWith("${") && val.endsWith("}")) {
            String inner = val.substring(2, val.length() - 1);
            int colon = inner.indexOf(':');
            String envKey = colon > 0 ? inner.substring(0, colon) : inner;
            String defVal = colon > 0 ? inner.substring(colon + 1) : fallback;
            String resolved = firstNonBlank(env.get(envKey), System.getenv(envKey));
            return resolved != null ? resolved : defVal;
        }
        return val;
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return null;
    }

    private record FixtureSpec(String fileName, DocumentType documentType) {}
}
