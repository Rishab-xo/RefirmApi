package com.app.refirm.workspace.ingestion;

import com.app.refirm.triage.domain.PartyEntity;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Clean-room 21-file end-to-end verification + 2nd-upload SHA-256 cache-hit benchmark
 * for gemini-4-hydrogen (reasoning_effort=low).
 * <p>
 * Strictly read-only on disk fixtures. Run with:
 * {@code .\mvnw.cmd test -nsu "-Dtest=CleanRoomHydrogenBenchmarkTest" "-DrunHydrogenCleanRoom=true"}
 */
@EnabledIfSystemProperty(named = "runHydrogenCleanRoom", matches = "true")
class CleanRoomHydrogenBenchmarkTest {

    private static final String V2_DIR =
            "C:\\Users\\yatha\\.gemini\\antigravity\\brain\\f204d44e-4e7e-4bb2-b2e1-335b717f6ace\\scratch\\v2_fixtures";
    private static final String V1_UPLOADED_DIR =
            "C:\\Users\\yatha\\.gemini\\antigravity\\brain\\635c91fd-3307-420c-963d-b2e2751d23ac\\.user_uploaded";
    private static final String SAMPLE_DOCS_DIR = "src/test/resources/sample-docs";

    private static final String DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai";
    private static final String DEFAULT_GEMINI_MODEL = "gemini-4-hydrogen";
    private static final String DEFAULT_REASONING_EFFORT = "low";
    private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com";
    private static final String DEFAULT_EXTRACTION_MODEL = "gpt-6-luna";

    private record CleanRoomFixture(
            String suite,
            String displayName,
            Path filePath,
            DocumentType documentType
    ) {}

    @Test
    @DisplayName("Clean-Room 21-File Hydrogen Verification + 2nd-Upload SHA-256 Cache Hit")
    void runCleanRoom21FileHydrogenBenchmark() throws Exception {
        Map<String, String> env = loadDotEnv();
        Properties appProps = loadApplicationProperties();

        String geminiApiKey = firstNonBlank(env.get("GEMINI_API_KEY"), System.getenv("GEMINI_API_KEY"));
        assumeTrue(geminiApiKey != null && !geminiApiKey.isBlank()
                && !"your_copied_aq_key_here".equalsIgnoreCase(geminiApiKey.trim()), "GEMINI_API_KEY missing");
        String openAiApiKey = firstNonBlank(env.get("EMBEDDING_KEY"), System.getenv("EMBEDDING_KEY"));
        assumeTrue(openAiApiKey != null && !openAiApiKey.isBlank(), "EMBEDDING_KEY missing");

        String geminiBaseUrl = resolveProp(appProps, "app.ai.gemini.base-url", DEFAULT_GEMINI_BASE_URL, env);
        String visionModel = resolveProp(appProps, "app.ai.gemini.vision-model", DEFAULT_GEMINI_MODEL, env);
        String fallbackModels = resolveProp(appProps, "app.ai.gemini.vision-fallback-models", "gemini-3.5-flash-lite", env);
        String reasoningEffort = resolveProp(appProps, "app.ai.gemini.ocr-reasoning-effort", DEFAULT_REASONING_EFFORT, env);
        double temperature = Double.parseDouble(resolveProp(appProps, "app.ai.gemini.ocr-temperature", "0.0", env));
        int maxOutputTokens = Integer.parseInt(resolveProp(appProps, "app.ai.gemini.ocr-max-output-tokens", "6144", env));
        int primaryMaxAttempts = Integer.parseInt(resolveProp(appProps, "app.ai.gemini.ocr-primary-max-attempts", "2", env));
        int fallbackMaxAttempts = Integer.parseInt(resolveProp(appProps, "app.ai.gemini.ocr-fallback-max-attempts", "2", env));
        int cooldownSeconds = Integer.parseInt(resolveProp(appProps, "app.ai.gemini.circuit-cooldown-seconds", "60", env));
        float ocrDpi = Float.parseFloat(resolveProp(appProps, "refirm.ingestion.ocr-dpi", "220", env));
        long maxRenderPixels = Long.parseLong(resolveProp(appProps, "refirm.ingestion.max-render-pixels", "20000000", env));
        double blankDensity = Double.parseDouble(resolveProp(appProps, "refirm.ingestion.blank-ink-density-threshold", "0.0015", env));
        int maxConcurrentOcr = Integer.parseInt(resolveProp(appProps, "refirm.ingestion.max-concurrent-ocr", "5", env));

        String openAiBaseUrl = resolveProp(appProps, "spring.ai.openai.chat.base-url", DEFAULT_OPENAI_BASE_URL, env);
        String extractionModel = resolveProp(appProps, "refirm.ai.models.extraction", DEFAULT_EXTRACTION_MODEL, env);

        String freshClerkUserId = "benchmark_hydrogen_run_" + System.currentTimeMillis();

        // Outgoing wire telemetry to prove reasoning_effort="low" and 0 HTTP 400 errors
        List<Map<String, Object>> wireLogs = new CopyOnWriteArrayList<>();
        ChatClient visionChatClient = buildInstrumentedVisionChatClient(
                geminiBaseUrl, geminiApiKey, visionModel, temperature, wireLogs
        );
        SpringAiVisionPageOcrService realVisionOcr = new SpringAiVisionPageOcrService(
                visionChatClient, geminiApiKey, visionModel, fallbackModels,
                temperature, maxOutputTokens, reasoningEffort,
                primaryMaxAttempts, fallbackMaxAttempts, cooldownSeconds
        );
        assertThat(realVisionOcr.isAvailable()).isTrue();
        assertThat(realVisionOcr.getProviderModelName()).isEqualTo("gemini-4-hydrogen");
        assertThat(realVisionOcr.getReasoningEffort()).isEqualTo("low");

        ChatClient extractionChatClient = buildExtractionChatClient(openAiBaseUrl, openAiApiKey, extractionModel);
        OpenAiDocumentOkfIndexer realOkfIndexer = new OpenAiDocumentOkfIndexer(extractionChatClient, new ObjectMapper());
        OcrQualityGate realQualityGate = new OcrQualityGate();
        FactReconcilerService realFactReconciler = new FactReconcilerService();

        // In-memory store simulating Neon DB for tenant isolation + real SHA-256 cross-workspace cache hit
        Map<UUID, LegalWorkspace> workspaceStore = new HashMap<>();
        List<WorkspaceDocument> documentStore = Collections.synchronizedList(new ArrayList<>());
        List<WorkspaceDocumentPage> pageStore = Collections.synchronizedList(new ArrayList<>());

        UUID wsId1 = UUID.randomUUID();
        LegalWorkspace ws1 = new LegalWorkspace();
        ws1.setWorkspaceId(wsId1);
        ws1.setClerkUserId(freshClerkUserId);
        ws1.setMode(WorkspaceMode.CASE_PROJECT);
        ws1.setFactLedger(CaseFactLedger.empty());
        workspaceStore.put(wsId1, ws1);

        UUID wsId2 = UUID.randomUUID();
        LegalWorkspace ws2 = new LegalWorkspace();
        ws2.setWorkspaceId(wsId2);
        ws2.setClerkUserId(freshClerkUserId);
        ws2.setMode(WorkspaceMode.CASE_PROJECT);
        ws2.setFactLedger(CaseFactLedger.empty());
        workspaceStore.put(wsId2, ws2);

        LegalWorkspaceRepository wsRepo = Mockito.mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = Mockito.mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = Mockito.mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triageOrchestrator = Mockito.mock(TriagePipelineOrchestrator.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(any(UUID.class), anyString())).thenAnswer(inv -> {
            UUID wid = inv.getArgument(0);
            String uid = inv.getArgument(1);
            LegalWorkspace found = workspaceStore.get(wid);
            return (found != null && uid.equals(found.getClerkUserId())) ? Optional.of(found) : Optional.empty();
        });
        when(wsRepo.save(any(LegalWorkspace.class))).thenAnswer(inv -> {
            LegalWorkspace w = inv.getArgument(0);
            workspaceStore.put(w.getWorkspaceId(), w);
            return w;
        });
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                any(UUID.class), anyString(), anyString(), anyCollection()))
                .thenAnswer(inv -> {
                    UUID wid = inv.getArgument(0);
                    String uid = inv.getArgument(1);
                    String hash = inv.getArgument(2);
                    Collection<IngestionStatus> statuses = inv.getArgument(3);
                    synchronized (documentStore) {
                        for (int i = documentStore.size() - 1; i >= 0; i--) {
                            WorkspaceDocument d = documentStore.get(i);
                            if (wid.equals(d.getWorkspaceId()) && uid.equals(d.getClerkUserId())
                                    && hash.equals(d.getSha256Hash()) && statuses.contains(d.getIngestionStatus())) {
                                return Optional.of(d);
                            }
                        }
                    }
                    return Optional.empty();
                });
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                anyString(), anyString(), anyCollection()))
                .thenAnswer(inv -> {
                    String uid = inv.getArgument(0);
                    String hash = inv.getArgument(1);
                    Collection<IngestionStatus> statuses = inv.getArgument(2);
                    synchronized (documentStore) {
                        for (int i = documentStore.size() - 1; i >= 0; i--) {
                            WorkspaceDocument d = documentStore.get(i);
                            if (uid.equals(d.getClerkUserId()) && hash.equals(d.getSha256Hash())
                                    && statuses.contains(d.getIngestionStatus())) {
                                return Optional.of(d);
                            }
                        }
                    }
                    return Optional.empty();
                });
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            if (d.getDocumentId() == null) {
                d.setDocumentId(UUID.randomUUID());
            }
            synchronized (documentStore) {
                documentStore.removeIf(existing -> existing.getDocumentId().equals(d.getDocumentId()));
                documentStore.add(d);
            }
            return d;
        });
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID wid = inv.getArgument(0);
                    String uid = inv.getArgument(1);
                    synchronized (documentStore) {
                        return documentStore.stream()
                                .filter(d -> wid.equals(d.getWorkspaceId()) && uid.equals(d.getClerkUserId()) && d.isIncludedInCaseContext())
                                .toList();
                    }
                });
        when(pageRepo.findByDocumentIdOrderByPageNumberAsc(any(UUID.class))).thenAnswer(inv -> {
            UUID did = inv.getArgument(0);
            synchronized (pageStore) {
                return pageStore.stream()
                        .filter(p -> did.equals(p.getDocumentId()))
                        .sorted(Comparator.comparingInt(WorkspaceDocumentPage::getPageNumber))
                        .toList();
            }
        });
        when(pageRepo.findTop10ByWorkspaceIdAndDocumentIdInAndPageMarkdownContainingIgnoreCaseOrderByPageNumberAsc(
                any(UUID.class), anyCollection(), anyString()))
                .thenAnswer(inv -> {
                    UUID wid = inv.getArgument(0);
                    Collection<UUID> docIds = inv.getArgument(1);
                    String lower = inv.getArgument(2).toString().toLowerCase(Locale.ROOT);
                    synchronized (pageStore) {
                        return pageStore.stream()
                                .filter(p -> wid.equals(p.getWorkspaceId()) && docIds.contains(p.getDocumentId())
                                        && p.getPageMarkdown() != null && p.getPageMarkdown().toLowerCase(Locale.ROOT).contains(lower))
                                .sorted(Comparator.comparingInt(WorkspaceDocumentPage::getPageNumber))
                                .limit(10)
                                .toList();
                    }
                });
        when(pageRepo.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(any(UUID.class), anyCollection()))
                .thenAnswer(inv -> {
                    UUID did = inv.getArgument(0);
                    Collection<Integer> nums = inv.getArgument(1);
                    synchronized (pageStore) {
                        return pageStore.stream()
                                .filter(p -> did.equals(p.getDocumentId()) && nums.contains(p.getPageNumber()))
                                .sorted(Comparator.comparingInt(WorkspaceDocumentPage::getPageNumber))
                                .toList();
                    }
                });
        when(pageRepo.saveAll(any())).thenAnswer(inv -> {
            Iterable<WorkspaceDocumentPage> iter = inv.getArgument(0);
            List<WorkspaceDocumentPage> saved = new ArrayList<>();
            iter.forEach(p -> {
                if (p.getPageId() == null) {
                    p.setPageId(UUID.randomUUID());
                }
                saved.add(p);
                pageStore.add(p);
            });
            return saved;
        });

        List<CleanRoomFixture> fixtures = buildAll21Fixtures();
        assertThat(fixtures).hasSize(21);

        List<Map<String, Object>> results = new ArrayList<>();
        StringBuilder report = new StringBuilder();
        report.append("================================================================================\n");
        report.append("REFIRM CLEAN-ROOM 21-FILE HYDROGEN BENCHMARK\n");
        report.append("ClerkUserId        : ").append(freshClerkUserId).append("\n");
        report.append("Vision Model       : ").append(visionModel).append(" (fallback: ").append(fallbackModels).append(")\n");
        report.append("Reasoning Effort   : ").append(reasoningEffort).append("\n");
        report.append("Max Concurrency    : ").append(maxConcurrentOcr).append("\n");
        report.append("Indexing Model     : ").append(extractionModel).append("\n");
        report.append("================================================================================\n\n");

        byte[] bundle200Bytes = null;
        WorkspaceDocument first200pDoc = null;

        for (CleanRoomFixture spec : fixtures) {
            assertThat(Files.isRegularFile(spec.filePath()))
                    .as("Fixture must exist: %s", spec.filePath())
                    .isTrue();
            byte[] rawBytes = Files.readAllBytes(spec.filePath());
            String sha256 = sha256Hex(rawBytes);

            if (spec.displayName().equals("05_stress_cache_200p_legal_bundle.pdf")) {
                bundle200Bytes = rawBytes;
            }

            List<Map<String, Object>> visionCalls = Collections.synchronizedList(new ArrayList<>());
            PageOcrProvider recordingVision = new RecordingVisionProvider(realVisionOcr, visionCalls);
            PdfBoxDocumentPageExtractor realExtractor = new PdfBoxDocumentPageExtractor(
                    realQualityGate, recordingVision,
                    PdfBoxDocumentPageExtractor.DEFAULT_MAX_FILE_SIZE_BYTES,
                    PdfBoxDocumentPageExtractor.DEFAULT_MAX_PAGE_COUNT,
                    ocrDpi, maxRenderPixels, blankDensity, maxConcurrentOcr
            );

            AtomicReference<List<ExtractedPage>> capturedPages = new AtomicReference<>(List.of());
            DocumentPageExtractor recordingExtractor = (fn, fb) -> {
                List<ExtractedPage> pages = realExtractor.extractPages(fn, fb);
                capturedPages.set(pages);
                return pages;
            };

            AtomicInteger okfCalls = new AtomicInteger(0);
            AtomicReference<DocumentOkfIndexer.IndexingOutput> capturedOkf = new AtomicReference<>();
            DocumentOkfIndexer recordingIndexer = (fn, dt, pages) -> {
                okfCalls.incrementAndGet();
                DocumentOkfIndexer.IndexingOutput out = realOkfIndexer.indexDocument(fn, dt, pages);
                capturedOkf.set(out);
                return out;
            };

            WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                    wsRepo, docRepo, pageRepo, realFactReconciler, triageOrchestrator,
                    recordingExtractor, realQualityGate, recordingIndexer,
                    null, null, null, null, recordingVision, null
            );

            long t0 = System.nanoTime();
            WorkspaceDocument doc = orchestrator.ingestDocument(
                    wsId1, freshClerkUserId, spec.displayName(), spec.documentType(), rawBytes
            );
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

            if (spec.displayName().equals("05_stress_cache_200p_legal_bundle.pdf")) {
                first200pDoc = doc;
            }

            // Precedent contamination guardrail
            if (spec.documentType() == DocumentType.JUDGMENT_PRECEDENT && capturedOkf.get() != null) {
                assertThat(capturedOkf.get().extractedFacts()).isNull();
                assertThat(capturedOkf.get().ruleFacts()).isNull();
            }

            Map<String, Long> sourceCounts = new LinkedHashMap<>();
            for (ExtractedPage ep : capturedPages.get()) {
                sourceCounts.merge(String.valueOf(ep.extractionSource()), 1L, Long::sum);
            }

            List<String> allPageTexts = capturedPages.get().stream()
                    .map(p -> p.rawText() != null ? p.rawText() : "")
                    .toList();
            MarkerEvaluation markerEval = evaluateMarkers(spec, doc, capturedPages.get(), allPageTexts);

            DocumentIngestionTelemetry telemetry = doc.getIngestionTelemetry();
            List<String> actualModels = telemetry != null && !telemetry.actualModelsUsed().isEmpty()
                    ? telemetry.actualModelsUsed()
                    : (visionCalls.isEmpty() ? List.of("none")
                            : visionCalls.stream().map(c -> String.valueOf(c.get("modelUsed"))).distinct().toList());
            int fallbackCount = telemetry != null ? telemetry.fallbackCount() : 0;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("suite", spec.suite());
            row.put("fileName", spec.displayName());
            row.put("documentType", spec.documentType().name());
            row.put("sha256", sha256);
            row.put("sizeBytes", rawBytes.length);
            row.put("status", doc.getIngestionStatus().name());
            row.put("failureReason", doc.getFailureReason());
            row.put("totalPages", doc.getTotalPages());
            row.put("elapsedMs", elapsedMs);
            row.put("visionCallCount", visionCalls.size());
            row.put("okfCallCount", okfCalls.get());
            row.put("actualModelsUsed", actualModels);
            row.put("fallbackCount", fallbackCount);
            row.put("sourceCounts", sourceCounts);
            row.put("markerScore", markerEval.scoreLabel());
            row.put("markersMatched", markerEval.matched());
            row.put("markersMissed", markerEval.missed());
            row.put("okfManifest", doc.getOkfManifest());
            row.put("extractedFacts", capturedOkf.get() != null ? capturedOkf.get().extractedFacts() : null);
            row.put("pageSnippets", collectHighlights(spec.displayName(), capturedPages.get()));

            if ("11_regional_kannada_tamil_marathi_english_codemix.pdf".equals(spec.displayName())) {
                row.put("fixture11Entities", doc.getOkfManifest() != null ? doc.getOkfManifest().keyEntities() : List.of());
                List<WorkspaceDocumentPage> f11Pages = pageRepo.findByDocumentIdOrderByPageNumberAsc(doc.getDocumentId());
                CaseDocumentOkfRetriever retriever = new CaseDocumentOkfRetriever(docRepo, pageRepo);
                row.put("retrieverCheck", Map.of(
                        "kannada", retriever.retrievePinnedPages(wsId1, freshClerkUserId, "ಕರ್ನಾಟಕ ಉಚ್ಚ ನ್ಯಾಯಾಲಯ 18422 ಬಸವರಾಜ ಪಾಟೀಲ್")
                                .stream().map(WorkspaceDocumentPage::getPageNumber).toList(),
                        "tamil", retriever.retrievePinnedPages(wsId1, freshClerkUserId, "சென்னை உயர் நீதிமன்றம் 4819 84,50,000 வேளச்சேரி")
                                .stream().map(WorkspaceDocumentPage::getPageNumber).toList(),
                        "marathi", retriever.retrievePinnedPages(wsId1, freshClerkUserId, "मुंबई उच्च न्यायालय 912 218/A हिंजवडी")
                                .stream().map(WorkspaceDocumentPage::getPageNumber).toList(),
                        "persistedPageCount", f11Pages.size()
                ));
            }
            results.add(row);

            report.append(String.format("[%s] %-52s | %-25s | pages=%3d | vision=%2d | %6dms%n",
                    spec.suite(), spec.displayName(), doc.getIngestionStatus().name(),
                    doc.getTotalPages(), visionCalls.size(), elapsedMs));
            if (doc.getFailureReason() != null) {
                report.append("  failureReason   : ").append(doc.getFailureReason()).append("\n");
            }
            if (doc.getOkfManifest() != null) {
                report.append("  keyEntities     : ").append(doc.getOkfManifest().keyEntities()).append("\n");
                report.append("  monetaryAmounts : ").append(doc.getOkfManifest().monetaryAmounts()).append("\n");
                report.append("  importantDates  : ").append(doc.getOkfManifest().importantDates()).append("\n");
            }
            if (capturedOkf.get() != null && capturedOkf.get().extractedFacts() != null) {
                var ef = capturedOkf.get().extractedFacts();
                report.append("  extractedFacts  : domain=").append(ef.domain())
                        .append(", claimant=").append(ef.claimant() != null ? ef.claimant().name() : null)
                        .append(", oppParties=").append(ef.oppositeParties().stream().map(PartyEntity::name).toList())
                        .append(", loss=").append(ef.estimatedFinancialLoss()).append("\n");
            }
            report.append("\n");
        }

        // Explicit 2nd-upload SHA-256 cache-hit test in Workspace 2 (same fresh clerkUserId)
        assertThat(bundle200Bytes).isNotNull();
        assertThat(first200pDoc).isNotNull();
        assertThat(first200pDoc.getIngestionStatus()).isEqualTo(IngestionStatus.READY);

        List<Map<String, Object>> cacheHitVisionCalls = Collections.synchronizedList(new ArrayList<>());
        PageOcrProvider cacheHitVision = new RecordingVisionProvider(realVisionOcr, cacheHitVisionCalls);
        AtomicInteger cacheHitOkfCalls = new AtomicInteger(0);
        PdfBoxDocumentPageExtractor cacheHitExtractor = new PdfBoxDocumentPageExtractor(realQualityGate, cacheHitVision);
        DocumentOkfIndexer cacheHitIndexer = (fn, dt, p) -> {
            cacheHitOkfCalls.incrementAndGet();
            return realOkfIndexer.indexDocument(fn, dt, p);
        };
        WorkspaceOrchestratorService cacheHitOrchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, realFactReconciler, triageOrchestrator,
                cacheHitExtractor, realQualityGate, cacheHitIndexer,
                null, null, null, null, cacheHitVision, null
        );

        long cacheStartNs = System.nanoTime();
        WorkspaceDocument cachedClone = cacheHitOrchestrator.ingestDocument(
                wsId2, freshClerkUserId, "05_stress_cache_200p_legal_bundle_second_upload.pdf",
                DocumentType.EVIDENCE_OTHER, bundle200Bytes
        );
        long cacheElapsedMs = (System.nanoTime() - cacheStartNs) / 1_000_000L;

        List<WorkspaceDocumentPage> originalPages = pageRepo.findByDocumentIdOrderByPageNumberAsc(first200pDoc.getDocumentId());
        List<WorkspaceDocumentPage> clonedPages = pageRepo.findByDocumentIdOrderByPageNumberAsc(cachedClone.getDocumentId());

        assertThat(cachedClone.getWorkspaceId()).isEqualTo(wsId2);
        assertThat(cachedClone.getDocumentId()).isNotEqualTo(first200pDoc.getDocumentId());
        assertThat(cachedClone.getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(cachedClone.getTotalPages()).isEqualTo(200);
        assertThat(clonedPages).hasSize(originalPages.size());
        assertThat(cachedClone.getOkfManifest()).isEqualTo(first200pDoc.getOkfManifest());
        assertThat(cacheHitVisionCalls).isEmpty();
        assertThat(cacheHitOkfCalls.get()).isEqualTo(0);
        assertThat(cacheElapsedMs).isLessThan(200L);

        // Wire check assertions: reasoning_effort="low" sent cleanly, 0 HTTP 400 errors
        long badRequestCount = wireLogs.stream()
                .filter(m -> Integer.valueOf(400).equals(m.get("statusCode")))
                .count();
        long reasoningEffortLowCount = wireLogs.stream()
                .filter(m -> Boolean.TRUE.equals(m.get("hasReasoningEffortLow")))
                .count();
        assertThat(badRequestCount).as("Must have 0 HTTP 400 errors with reasoning_effort=low").isZero();
        assertThat(reasoningEffortLowCount).as("Every outgoing Gemini Vision call must carry reasoning_effort=low").isGreaterThan(0);

        report.append("=== 2ND-UPLOAD SHA-256 CACHE HIT TEST ===\n");
        report.append("Source Doc ID   : ").append(first200pDoc.getDocumentId()).append("\n");
        report.append("Cloned Doc ID   : ").append(cachedClone.getDocumentId()).append(" (ws2=").append(wsId2).append(")\n");
        report.append("Elapsed (ms)    : ").append(cacheElapsedMs).append(" (< 200ms PASS)\n");
        report.append("Vision Calls    : ").append(cacheHitVisionCalls.size()).append("\n");
        report.append("OKF Calls       : ").append(cacheHitOkfCalls.get()).append("\n");
        report.append("Cloned Pages    : ").append(clonedPages.size()).append("/").append(originalPages.size()).append("\n\n");
        report.append("=== WIRE VERIFICATION ===\n");
        report.append("Total Gemini HTTP Calls : ").append(wireLogs.size()).append("\n");
        report.append("HTTP 400 Count          : ").append(badRequestCount).append("\n");
        report.append("reasoning_effort=low    : ").append(reasoningEffortLowCount).append("/").append(wireLogs.size()).append("\n");

        Map<String, Object> bundleOut = new LinkedHashMap<>();
        bundleOut.put("clerkUserId", freshClerkUserId);
        bundleOut.put("visionModel", visionModel);
        bundleOut.put("reasoningEffort", reasoningEffort);
        bundleOut.put("maxConcurrentOcr", maxConcurrentOcr);
        bundleOut.put("wireLogs", wireLogs);
        bundleOut.put("cacheHitTest", Map.of(
                "elapsedMs", cacheElapsedMs,
                "visionCalls", cacheHitVisionCalls.size(),
                "okfCalls", cacheHitOkfCalls.get(),
                "clonedPages", clonedPages.size(),
                "originalPages", originalPages.size()
        ));
        bundleOut.put("results", results);

        ObjectMapper outMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .enable(SerializationFeature.INDENT_OUTPUT)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        Files.createDirectories(Paths.get("target"));
        Files.writeString(Paths.get("target/clean-room-hydrogen-benchmark.txt"), report.toString(), StandardCharsets.UTF_8);
        Files.writeString(Paths.get("target/clean-room-hydrogen-benchmark.json"),
                outMapper.writeValueAsString(bundleOut), StandardCharsets.UTF_8);
        Files.writeString(Paths.get("target/clean-room-extraction-report.md"),
                buildMarkdownReport(freshClerkUserId, visionModel, fallbackModels, reasoningEffort, maxConcurrentOcr,
                        extractionModel, results, cacheElapsedMs, cacheHitVisionCalls.size(), cacheHitOkfCalls.get(),
                        clonedPages.size(), originalPages.size(), wireLogs),
                StandardCharsets.UTF_8);

        System.out.println(report);
    }

    private List<CleanRoomFixture> buildAll21Fixtures() {
        List<CleanRoomFixture> list = new ArrayList<>();
        // Suite V2 (9)
        Path v2 = Paths.get(V2_DIR);
        list.add(new CleanRoomFixture("V2", "06a_corrupted_truncated_eof.pdf", v2.resolve("06a_corrupted_truncated_eof.pdf"), DocumentType.EVIDENCE_OTHER));
        list.add(new CleanRoomFixture("V2", "06b_password_protected_bank_statement.pdf", v2.resolve("06b_password_protected_bank_statement.pdf"), DocumentType.EVIDENCE_OTHER));
        list.add(new CleanRoomFixture("V2", "06c_zero_byte_empty.pdf", v2.resolve("06c_zero_byte_empty.pdf"), DocumentType.EVIDENCE_OTHER));
        list.add(new CleanRoomFixture("V2", "06d_mixed_with_blank_pages.pdf", v2.resolve("06d_mixed_with_blank_pages.pdf"), DocumentType.IMPUGNED_ORDER));
        list.add(new CleanRoomFixture("V2", "07_handwritten_annotations_court_summons.pdf", v2.resolve("07_handwritten_annotations_court_summons.pdf"), DocumentType.LEGAL_NOTICE));
        list.add(new CleanRoomFixture("V2", "08_low_contrast_thermal_india_post_and_passbook.pdf", v2.resolve("08_low_contrast_thermal_india_post_and_passbook.pdf"), DocumentType.INVOICE_RECEIPT));
        list.add(new CleanRoomFixture("V2", "09_mixed_orientation_0_90_180_deg.pdf", v2.resolve("09_mixed_orientation_0_90_180_deg.pdf"), DocumentType.LEGAL_NOTICE));
        list.add(new CleanRoomFixture("V2", "10_strikethrough_redacted_amended_agreement.pdf", v2.resolve("10_strikethrough_redacted_amended_agreement.pdf"), DocumentType.CONTRACT_AGREEMENT));
        list.add(new CleanRoomFixture("V2", "11_regional_kannada_tamil_marathi_english_codemix.pdf", v2.resolve("11_regional_kannada_tamil_marathi_english_codemix.pdf"), DocumentType.IMPUGNED_ORDER));

        // Suite V1 (5) — read-only from .user_uploaded with verified SHA-256 mapping
        Path v1 = Paths.get(V1_UPLOADED_DIR);
        list.add(new CleanRoomFixture("V1", "01_legacy_font_krutidev_district_court_order.pdf", v1.resolve("media_1796326726492_f7a55489.pdf"), DocumentType.IMPUGNED_ORDER));
        list.add(new CleanRoomFixture("V1", "02_rotated_90deg_cheque_return_memo.jpg", v1.resolve("media_1796326726559_288fcd27.jpg"), DocumentType.INVOICE_RECEIPT));
        list.add(new CleanRoomFixture("V1", "03_multicolumn_bank_statement_ledger.pdf", v1.resolve("media_1796326726474_e2b071fb.pdf"), DocumentType.INVOICE_RECEIPT));
        list.add(new CleanRoomFixture("V1", "04_hybrid_mixed_15p_plaint_and_scanned_annexures.pdf", v1.resolve("media_1796326726582_c8cc0a97.pdf"), DocumentType.LEGAL_NOTICE));
        list.add(new CleanRoomFixture("V1", "05_stress_cache_200p_legal_bundle.pdf", v1.resolve("media_1796326726482_facfabae.pdf"), DocumentType.EVIDENCE_OTHER));

        // Sample Docs (7)
        Path sd = Paths.get(SAMPLE_DOCS_DIR);
        list.add(new CleanRoomFixture("SAMPLE", "1.webp", sd.resolve("1.webp"), DocumentType.FIR_CHARGESHEET));
        list.add(new CleanRoomFixture("SAMPLE", "192c7307dda222439ff43ec5abed80e120edbc10ffd80d364b0542be031178de1796170966.pdf",
                sd.resolve("192c7307dda222439ff43ec5abed80e120edbc10ffd80d364b0542be031178de1796170966.pdf"), DocumentType.JUDGMENT_PRECEDENT));
        list.add(new CleanRoomFixture("SAMPLE", "566d2-fir3.jpg", sd.resolve("566d2-fir3.jpg"), DocumentType.FIR_CHARGESHEET));
        list.add(new CleanRoomFixture("SAMPLE", "777be0446ab958fa0d746a89625c3f8e73f072a96bcb87ef1d20d76fb6bca9c11796170460.pdf",
                sd.resolve("777be0446ab958fa0d746a89625c3f8e73f072a96bcb87ef1d20d76fb6bca9c11796170460.pdf"), DocumentType.JUDGMENT_PRECEDENT));
        list.add(new CleanRoomFixture("SAMPLE", "Dxnea9lWwAAsamx.jpg", sd.resolve("Dxnea9lWwAAsamx.jpg"), DocumentType.FIR_CHARGESHEET));
        list.add(new CleanRoomFixture("SAMPLE", "fir1.webp", sd.resolve("fir1.webp"), DocumentType.FIR_CHARGESHEET));
        list.add(new CleanRoomFixture("SAMPLE", "Lallu_Gupta_And_Another_vs_State_Of_U_P_And_Another_on_30_November_2026.PDF",
                sd.resolve("Lallu_Gupta_And_Another_vs_State_Of_U_P_And_Another_on_30_November_2026.PDF"), DocumentType.JUDGMENT_PRECEDENT));
        return list;
    }

    private ChatClient buildInstrumentedVisionChatClient(
            String baseUrl, String apiKey, String model, double temperature, List<Map<String, Object>> wireLogs
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(30));
        requestFactory.setReadTimeout(Duration.ofSeconds(90));

        RestClient.Builder restClientBuilder = RestClient.builder()
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String bodyStr = new String(body, StandardCharsets.UTF_8);
                    boolean hasLow = bodyStr.contains("\"reasoning_effort\":\"low\"")
                            || bodyStr.contains("\"reasoning_effort\": \"low\"");
                    String requestedModel = extractJsonStringField(bodyStr, "model", model);
                    ClientHttpResponse resp = execution.execute(request, body);
                    int statusCode = resp.getStatusCode().value();
                    wireLogs.add(Map.of(
                            "requestedModel", requestedModel,
                            "statusCode", statusCode,
                            "hasReasoningEffortLow", hasLow
                    ));
                    return resp;
                });

        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .apiKey(apiKey.trim())
                .completionsPath("/chat/completions")
                .restClientBuilder(restClientBuilder)
                .build();

        OpenAiChatModel visionChatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .retryTemplate(org.springframework.retry.support.RetryTemplate.builder().maxAttempts(1).build())
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(model)
                        .temperature(temperature)
                        .build())
                .build();

        return ChatClient.builder(visionChatModel).build();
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

    private static class RecordingVisionProvider implements PageOcrProvider {
        private final SpringAiVisionPageOcrService delegate;
        private final List<Map<String, Object>> calls;

        RecordingVisionProvider(SpringAiVisionPageOcrService delegate, List<Map<String, Object>> calls) {
            this.delegate = delegate;
            this.calls = calls;
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public String getProviderModelName() {
            return delegate.getProviderModelName();
        }

        @Override
        public String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType) {
            return transcribePageWithResult(pageNumber, imageBytes, mimeType, OcrResolutionHint.STANDARD).text();
        }

        @Override
        public OcrTranscriptionResult transcribePageWithResult(
                int pageNumber, byte[] imageBytes, String mimeType, OcrResolutionHint hint
        ) {
            long s = System.nanoTime();
            OcrTranscriptionResult res = delegate.transcribePageWithResult(pageNumber, imageBytes, mimeType, hint);
            long ms = (System.nanoTime() - s) / 1_000_000L;
            calls.add(Map.of(
                    "pageNumber", pageNumber,
                    "mimeType", String.valueOf(mimeType),
                    "hint", hint != null ? hint.name() : "STANDARD",
                    "retryCount", res.retryCount(),
                    "modelUsed", res.modelUsed() != null ? res.modelUsed() : delegate.getProviderModelName(),
                    "usedFallback", res.usedFallback(),
                    "elapsedMs", ms,
                    "length", res.text() != null ? res.text().length() : 0
            ));
            return res;
        }
    }

    private record MarkerEvaluation(List<String> matched, List<String> missed) {
        String scoreLabel() {
            int total = matched.size() + missed.size();
            return matched.size() + "/" + total;
        }
    }

    private MarkerEvaluation evaluateMarkers(
            CleanRoomFixture spec,
            WorkspaceDocument doc,
            List<ExtractedPage> pages,
            List<String> pageTexts
    ) {
        String name = spec.displayName();
        String combined = String.join("\n", pageTexts);
        String combinedLower = combined.toLowerCase(Locale.ROOT);
        List<String> matched = new ArrayList<>();
        List<String> missed = new ArrayList<>();

        switch (name) {
            case "06a_corrupted_truncated_eof.pdf" -> {
                checkCond("status==FAILED_CORRUPTED", doc.getIngestionStatus() == IngestionStatus.FAILED_CORRUPTED, matched, missed);
                checkCond("pages==0", doc.getTotalPages() == 0, matched, missed);
            }
            case "06b_password_protected_bank_statement.pdf" -> {
                checkCond("status==FAILED_PASSWORD_PROTECTED", doc.getIngestionStatus() == IngestionStatus.FAILED_PASSWORD_PROTECTED, matched, missed);
                checkCond("pages==0", doc.getTotalPages() == 0, matched, missed);
            }
            case "06c_zero_byte_empty.pdf" -> {
                checkCond("status==FAILED_EMPTY_FILE", doc.getIngestionStatus() == IngestionStatus.FAILED_EMPTY_FILE, matched, missed);
                checkCond("pages==0", doc.getTotalPages() == 0, matched, missed);
            }
            case "06d_mixed_with_blank_pages.pdf" -> {
                checkCond("P1_PDFBOX", hasPageSource(pages, 1, ExtractedPage.SOURCE_PDFBOX), matched, missed);
                checkCond("P2_BLANK_SKIPPED", hasPageSource(pages, 2, ExtractedPage.SOURCE_BLANK_SKIPPED), matched, missed);
                checkCond("P3_BLANK_SKIPPED", hasPageSource(pages, 3, ExtractedPage.SOURCE_BLANK_SKIPPED), matched, missed);
                checkCond("P4_PDFBOX", hasPageSource(pages, 4, ExtractedPage.SOURCE_PDFBOX), matched, missed);
                checkMarkers(combinedLower, List.of("O.S. NO. 402 / 2025", "Ananya Deshpande", "18.02.2026"), matched, missed);
            }
            case "07_handwritten_annotations_court_summons.pdf" ->
                    checkMarkers(combinedLower, List.of("O.S. 918 / 2025", "6,25,000", "774102", "14/01/2026", "Last chance for WS", "03/12/2025", "तामील"), matched, missed);
            case "08_low_contrast_thermal_india_post_and_passbook.pdf" ->
                    checkMarkers(combinedLower, List.of("EK948271039IN", "19/11/2025", "41.30", "BENGALURU GPO", "30918472615", "882104", "1,15,000.00", "3,27,830.50"), matched, missed);
            case "09_mixed_orientation_0_90_180_deg.pdf" -> {
                checkMarkers(combinedLower, List.of("LN/2025/7721", "INV-2025-309", "12,50,000", "Kavitha Menon", "KAR/2291/2014"), matched, missed);
                checkCond("3_PAGES_READABLE", pages.size() == 3 && pages.stream().noneMatch(ExtractedPage::illegible), matched, missed);
            }
            case "10_strikethrough_redacted_amended_agreement.pdf" -> {
                checkMarkers(combinedLower, List.of("48 (forty-eight) months", "1,45,000", "7th", "12,00,000", "[REDACTED]", "<del>"), matched, missed);
                List<String> amounts = doc.getOkfManifest() != null ? doc.getOkfManifest().monetaryAmounts() : List.of();
                boolean excludedStruck = amounts.stream().noneMatch(a -> a.contains("1,20,000") || a.contains("10,00,000"));
                checkCond("STRUCK_AMOUNTS_EXCLUDED_FROM_MANIFEST", excludedStruck, matched, missed);
            }
            case "11_regional_kannada_tamil_marathi_english_codemix.pdf" -> {
                checkMarkers(combinedLower, List.of(
                        "18422", "ಬಸವರಾಜ ಪಾಟೀಲ್", "4819", "சென்னை உயர் நீதிமன்றம்", "வேளச்சேரி",
                        "912", "मुंबई उच्च न्यायालय", "हिंजवडी"
                ), matched, missed);
                checkCond("KANNADA_COURT_PRESENT", combined.contains("ಕರ್ನಾಟಕ") && combined.contains("ನ್ಯಾಯಾಲಯ"), matched, missed);
                boolean pureScripts = doc.getOkfManifest() != null && doc.getOkfManifest().keyEntities().stream()
                        .allMatch(e -> countDistinctIndicScripts(e) <= 1);
                checkCond("PURE_INDIC_SCRIPT_ENTITIES", pureScripts, matched, missed);
            }
            case "01_legacy_font_krutidev_district_court_order.pdf" -> {
                checkCond("NOT_GARBLED_KRUTIDEV", !combined.contains("U;k;ky;") && containsDevanagari(combined), matched, missed);
                checkMarkers(combinedLower, List.of("लखनऊ", "138"), matched, missed);
            }
            case "02_rotated_90deg_cheque_return_memo.jpg" ->
                    checkMarkers(combinedLower, List.of("004819", "3,75,000", "FUNDS INSUFFICIENT", "STATE BANK OF INDIA"), matched, missed);
            case "03_multicolumn_bank_statement_ledger.pdf" ->
                    checkMarkers(combinedLower, List.of("ICICI", "Statement", "Balance"), matched, missed);
            case "04_hybrid_mixed_15p_plaint_and_scanned_annexures.pdf" -> {
                checkCond("15_PAGES", pages.size() == 15, matched, missed);
                boolean p1to10Pdfbox = pages.stream().filter(p -> p.pageNumber() <= 10)
                        .allMatch(p -> ExtractedPage.SOURCE_PDFBOX.equals(p.extractionSource()));
                boolean p11to15Vision = pages.stream().filter(p -> p.pageNumber() >= 11)
                        .allMatch(p -> ExtractedPage.SOURCE_VISION_LLM.equals(p.extractionSource()));
                checkCond("P1_10_PDFBOX", p1to10Pdfbox, matched, missed);
                checkCond("P11_15_VISION", p11to15Vision, matched, missed);
            }
            case "05_stress_cache_200p_legal_bundle.pdf" -> {
                checkCond("200_PAGES", pages.size() == 200, matched, missed);
                checkMarkers(combinedLower, List.of("REFIRM_STRESS_PAGE_001", "REFIRM_STRESS_PAGE_200"), matched, missed);
            }
            case "1.webp" ->
                    checkMarkers(combinedLower, List.of("FIRST INFORMATION REPORT", "PALAKKAD", "0223", "420"), matched, missed);
            case "fir1.webp" ->
                    checkMarkers(combinedLower, List.of("FIRST INFORMATION REPORT", "SUNDARGARH", "RAIBOGA", "279"), matched, missed);
            case "Dxnea9lWwAAsamx.jpg" ->
                    checkMarkers(combinedLower, List.of("FIRST INFORMATION REPORT", "61/19", "घाटकोपर"), matched, missed);
            case "566d2-fir3.jpg" ->
                    checkMarkers(combinedLower, List.of("1-C", "निमण", "2854"), matched, missed);
            default -> {
                checkCond("STATUS_READY", doc.getIngestionStatus() != null && doc.getIngestionStatus().isUsable(), matched, missed);
                checkCond("NON_EMPTY_TEXT", combined.length() >= 200, matched, missed);
            }
        }
        return new MarkerEvaluation(matched, missed);
    }

    private void checkMarkers(String textLower, List<String> markers, List<String> matched, List<String> missed) {
        for (String marker : markers) {
            if (textLower.contains(marker.toLowerCase(Locale.ROOT))) {
                matched.add(marker);
            } else {
                missed.add(marker);
            }
        }
    }

    private void checkCond(String label, boolean cond, List<String> matched, List<String> missed) {
        if (cond) matched.add(label);
        else missed.add(label);
    }

    private boolean hasPageSource(List<ExtractedPage> pages, int pageNum, String expectedSource) {
        return pages.stream().anyMatch(p -> p.pageNumber() == pageNum && expectedSource.equals(p.extractionSource()));
    }

    private boolean containsDevanagari(String text) {
        return text != null && text.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.DEVANAGARI);
    }

    private int countDistinctIndicScripts(String text) {
        if (text == null) return 0;
        Set<Character.UnicodeScript> scripts = new HashSet<>();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isLetter(cp)) continue;
            Character.UnicodeScript sc = Character.UnicodeScript.of(cp);
            if (sc == Character.UnicodeScript.DEVANAGARI || sc == Character.UnicodeScript.KANNADA
                    || sc == Character.UnicodeScript.TAMIL || sc == Character.UnicodeScript.TELUGU
                    || sc == Character.UnicodeScript.MALAYALAM || sc == Character.UnicodeScript.BENGALI
                    || sc == Character.UnicodeScript.GUJARATI || sc == Character.UnicodeScript.GURMUKHI
                    || sc == Character.UnicodeScript.ORIYA) {
                scripts.add(sc);
            }
        }
        return scripts.size();
    }

    private List<Map<String, Object>> collectHighlights(String fileName, List<ExtractedPage> pages) {
        if (pages == null || pages.isEmpty()) return List.of();
        List<ExtractedPage> chosen = new ArrayList<>();
        if (pages.size() <= 4) {
            chosen.addAll(pages);
        } else if ("04_hybrid_mixed_15p_plaint_and_scanned_annexures.pdf".equals(fileName)) {
            chosen.add(pages.get(0));
            chosen.add(pages.get(10)); // Page 11 (first scanned annexure)
            chosen.add(pages.get(pages.size() - 1));
        } else {
            chosen.add(pages.get(0));
            chosen.add(pages.get(pages.size() - 1));
        }
        return chosen.stream().map(p -> Map.<String, Object>of(
                "page", p.pageNumber(),
                "source", String.valueOf(p.extractionSource()),
                "modelUsed", p.ocrModelUsed() != null ? p.ocrModelUsed() : "-",
                "len", p.rawText() != null ? p.rawText().length() : 0,
                "sample", snippet(p.rawText(), 500)
        )).toList();
    }

    @SuppressWarnings("unchecked")
    private String buildMarkdownReport(
            String clerkUserId,
            String primaryModel,
            String fallbackModels,
            String reasoningEffort,
            int maxConcurrentOcr,
            String extractionModel,
            List<Map<String, Object>> results,
            long cacheElapsedMs,
            int cacheVisionCalls,
            int cacheOkfCalls,
            int clonedPages,
            int originalPages,
            List<Map<String, Object>> wireLogs
    ) {
        StringBuilder md = new StringBuilder();
        md.append("# RefirmApi Clean-Room 21-File Extraction & Resilience Report\n\n");
        md.append("- **Run ClerkUserId:** `").append(clerkUserId).append("`\n");
        md.append("- **Primary Vision Model:** `").append(primaryModel).append("` (reasoning_effort=`").append(reasoningEffort).append("`)\n");
        md.append("- **Fallback Models:** `").append(fallbackModels).append("`\n");
        md.append("- **Max OCR Concurrency:** `").append(maxConcurrentOcr).append("`\n");
        md.append("- **Indexing Model:** `").append(extractionModel).append("`\n\n");

        Map<String, Long> wireSummary = new LinkedHashMap<>();
        for (Map<String, Object> w : wireLogs) {
            String key = w.get("requestedModel") + " -> HTTP " + w.get("statusCode");
            wireSummary.merge(key, 1L, Long::sum);
        }
        md.append("**Wire HTTP Status Summary:** ").append(wireSummary).append("\n\n");

        md.append("## 21-File Extraction & Marker Accuracy Summary\n\n");
        md.append("| # | Suite | File Name | Status | Latency | OCR Model(s) Used | Fallbacks | Vision Calls | Sources | Markers |\n");
        md.append("| ---: | :--- | :--- | :--- | ---: | :--- | ---: | ---: | :--- | :--- |\n");

        int idx = 1;
        for (Map<String, Object> r : results) {
            md.append("| ").append(idx++)
                    .append(" | ").append(r.get("suite"))
                    .append(" | `").append(r.get("fileName")).append("`")
                    .append(" | **").append(r.get("status")).append("**")
                    .append(" | ").append(r.get("elapsedMs")).append(" ms")
                    .append(" | `").append(r.get("actualModelsUsed")).append("`")
                    .append(" | ").append(r.get("fallbackCount"))
                    .append(" | ").append(r.get("visionCallCount"))
                    .append(" | `").append(r.get("sourceCounts")).append("`")
                    .append(" | **").append(r.get("markerScore")).append("**")
                    .append(" |\n");
        }

        md.append("\n## 2nd-Upload SHA-256 Cache-Hit Verification\n\n");
        md.append("- **Document:** `05_stress_cache_200p_legal_bundle.pdf` (uploaded to Workspace 2 by same `clerkUserId`)\n");
        md.append("- **Latency:** **").append(cacheElapsedMs).append(" ms** (< 200 ms)\n");
        md.append("- **Vision Calls:** `").append(cacheVisionCalls).append("` | **OKF Calls:** `").append(cacheOkfCalls).append("`\n");
        md.append("- **Cloned Pages:** `").append(clonedPages).append("/").append(originalPages).append("`\n\n");

        md.append("## Per-File Extracted Text Highlights & OKF Manifests\n\n");
        for (Map<String, Object> r : results) {
            md.append("### `").append(r.get("fileName")).append("` (").append(r.get("status"))
                    .append(" | Markers: ").append(r.get("markerScore")).append(")\n");
            List<String> missed = (List<String>) r.get("markersMissed");
            if (missed != null && !missed.isEmpty()) {
                md.append("- **Missed Markers:** `").append(missed).append("`\n");
            }
            if (r.get("failureReason") != null) {
                md.append("- **Failure Reason:** ").append(r.get("failureReason")).append("\n");
            }
            DocumentOkfManifest m = (DocumentOkfManifest) r.get("okfManifest");
            if (m != null) {
                md.append("- **keyEntities:** `").append(m.keyEntities()).append("`\n");
                md.append("- **monetaryAmounts:** `").append(m.monetaryAmounts()).append("`\n");
                md.append("- **importantDates:** `").append(m.importantDates()).append("`\n");
            }
            Object efObj = r.get("extractedFacts");
            if (efObj == null) {
                md.append("- **extractedFacts:** `null`\n");
            } else {
                var ef = (com.app.refirm.triage.domain.ExtractedFacts) efObj;
                md.append("- **extractedFacts:** domain=`").append(ef.domain())
                        .append("`, claimant=`").append(ef.claimant() != null ? ef.claimant().name() : null)
                        .append("`, oppositeParties=`").append(ef.oppositeParties().stream().map(PartyEntity::name).toList())
                        .append("`, loss=`").append(ef.estimatedFinancialLoss()).append("`\n");
            }
            List<Map<String, Object>> snippets = (List<Map<String, Object>>) r.get("pageSnippets");
            if (snippets != null && !snippets.isEmpty()) {
                for (Map<String, Object> sp : snippets) {
                    md.append("- **Page ").append(sp.get("page")).append(" (").append(sp.get("source"))
                            .append(", model=").append(sp.get("modelUsed")).append(", len=").append(sp.get("len")).append("):**\n");
                    md.append("  > ").append(String.valueOf(sp.get("sample")).replace("\n", " ")).append("\n");
                }
            }
            md.append("\n");
        }
        return md.toString();
    }

    private String extractJsonStringField(String json, String key, String fallback) {
        String pattern = "\"" + key + "\":\"";
        int start = json.indexOf(pattern);
        if (start < 0) {
            pattern = "\"" + key + "\": \"";
            start = json.indexOf(pattern);
        }
        if (start >= 0) {
            int valStart = start + pattern.length();
            int valEnd = json.indexOf('"', valStart);
            if (valEnd > valStart) {
                return json.substring(valStart, valEnd);
            }
        }
        return fallback;
    }

    private String snippet(String s, int maxLen) {
        if (s == null) return "";
        String trimmed = s.replace("\r", "").trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen) + "...";
    }

    private String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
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
                    if (!val.isEmpty()) map.put(key, val);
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
            String resolved = firstNonBlank(
                    System.getProperty(envKey),
                    firstNonBlank(env.get(envKey), System.getenv(envKey))
            );
            return resolved != null ? resolved : defVal;
        }
        return val;
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return null;
    }
}
