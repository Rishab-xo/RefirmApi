package com.app.refirm.workspace.ingestion;

import com.app.refirm.core.config.AiConfig;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.ExtractedPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Live end-to-end ingestion, OCR quality gate, and Map-Reduce OKF indexing benchmark
 * across real court judgment PDFs and scanned/multilingual FIR images in {@code src/test/resources/sample-docs/}.
 * <p>
 * Run with: {@code .\mvnw.cmd test "-Dtest=VisionOcrLiveSmokeTest" "-DrunLiveVisionTest=true"}
 */
@EnabledIfSystemProperty(named = "runLiveVisionTest", matches = "true")
class VisionOcrLiveSmokeTest {

    private static final String DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai";
    private static final String DEFAULT_GEMINI_MODEL = "gemini-4-hydrogen";
    private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com";
    private static final String DEFAULT_EXTRACTION_MODEL = "gpt-6-luna";

    @Test
    @DisplayName("Live end-to-end ingestion & OKF benchmark on src/test/resources/sample-docs/")
    void runLiveSampleDocsBenchmark() throws IOException {
        Map<String, String> env = loadDotEnv();
        Properties appProps = loadApplicationProperties();

        String geminiApiKey = firstNonBlank(env.get("GEMINI_API_KEY"), System.getenv("GEMINI_API_KEY"));
        assumeTrue(
                geminiApiKey != null && !geminiApiKey.isBlank() && !"your_copied_aq_key_here".equalsIgnoreCase(geminiApiKey.trim()),
                "GEMINI_API_KEY is missing or still set to placeholder in .env"
        );

        String geminiBaseUrl = resolveProp(appProps, "app.ai.gemini.base-url", DEFAULT_GEMINI_BASE_URL, env);
        String geminiVisionModel = resolveProp(appProps, "app.ai.gemini.vision-model", DEFAULT_GEMINI_MODEL, env);

        String openAiApiKey = firstNonBlank(env.get("EMBEDDING_KEY"), System.getenv("EMBEDDING_KEY"));
        String openAiBaseUrl = resolveProp(appProps, "spring.ai.openai.chat.base-url", DEFAULT_OPENAI_BASE_URL, env);
        String extractionModel = resolveProp(appProps, "refirm.ai.models.extraction", DEFAULT_EXTRACTION_MODEL, env);

        AiConfig aiConfig = new AiConfig();
        ChatClient visionChatClient = aiConfig.visionChatClient(geminiApiKey, geminiBaseUrl, geminiVisionModel);
        SpringAiVisionPageOcrService ocrService = new SpringAiVisionPageOcrService(visionChatClient, geminiApiKey);
        assertThat(ocrService.isAvailable()).isTrue();

        ChatClient extractionChatClient = buildExtractionChatClient(openAiBaseUrl, openAiApiKey, extractionModel);
        OcrQualityGate qualityGate = new OcrQualityGate();
        PdfBoxDocumentPageExtractor pageExtractor = new PdfBoxDocumentPageExtractor(qualityGate, ocrService);
        OpenAiDocumentOkfIndexer okfIndexer = new OpenAiDocumentOkfIndexer(extractionChatClient, new ObjectMapper());

        Path sampleDocsDir = Paths.get("src/test/resources/sample-docs");
        assertThat(Files.isDirectory(sampleDocsDir))
                .as("Sample docs directory must exist: %s", sampleDocsDir.toAbsolutePath())
                .isTrue();

        List<Path> sampleFiles;
        try (Stream<Path> walk = Files.walk(sampleDocsDir)) {
            sampleFiles = walk.filter(Files::isRegularFile)
                    .filter(p -> isSupportedDoc(p.getFileName().toString()))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
        }
        assertThat(sampleFiles).isNotEmpty();

        StringBuilder report = new StringBuilder();
        report.append("================================================================================\n");
        report.append("REFIRM LIVE INGESTION & OKF INDEXING BENCHMARK\n");
        report.append("Vision Model   : ").append(geminiVisionModel).append("\n");
        report.append("Indexing Model : ").append(extractionModel).append("\n");
        report.append("Files Count    : ").append(sampleFiles.size()).append("\n");
        report.append("================================================================================\n\n");

        for (Path file : sampleFiles) {
            String fileName = file.getFileName().toString();
            DocumentType docType = fileName.toLowerCase(Locale.ROOT).endsWith(".pdf")
                    ? DocumentType.JUDGMENT_PRECEDENT
                    : DocumentType.FIR_CHARGESHEET;

            long totalStartNs = System.nanoTime();
            byte[] bytes = Files.readAllBytes(file);

            long extractStartNs = System.nanoTime();
            List<ExtractedPage> extractedPages = pageExtractor.extractPages(fileName, bytes);
            long extractMs = (System.nanoTime() - extractStartNs) / 1_000_000L;

            OcrQualityGate.QualityCheckResult qualityResult = qualityGate.evaluate(extractedPages);
            List<ExtractedPage> pagesForIndexing = (qualityResult.sanitizedPages() != null && !qualityResult.sanitizedPages().isEmpty())
                    ? qualityResult.sanitizedPages()
                    : extractedPages;

            long indexStartNs = System.nanoTime();
            DocumentOkfIndexer.IndexingOutput okfOutput = okfIndexer.indexDocument(fileName, docType, pagesForIndexing);
            long indexMs = (System.nanoTime() - indexStartNs) / 1_000_000L;
            long totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L;

            long pdfboxCount = pagesForIndexing.stream().filter(p -> ExtractedPage.SOURCE_PDFBOX.equals(p.extractionSource())).count();
            long visionCount = pagesForIndexing.stream().filter(p -> ExtractedPage.SOURCE_VISION_LLM.equals(p.extractionSource())).count();
            long illegibleCount = pagesForIndexing.stream().filter(p -> ExtractedPage.SOURCE_ILLEGIBLE.equals(p.extractionSource()) || p.illegible()).count();

            report.append("--------------------------------------------------------------------------------\n");
            report.append("FILE           : ").append(fileName).append("\n");
            report.append("DOCUMENT TYPE  : ").append(docType).append("\n");
            report.append("TOTAL PAGES    : ").append(pagesForIndexing.size()).append("\n");
            report.append("ELAPSED (ms)   : total=").append(totalMs)
                    .append(" (extract=").append(extractMs)
                    .append("ms, index=").append(indexMs).append("ms)\n");
            report.append("ROUTING COUNTS : PDFBOX=").append(pdfboxCount)
                    .append(", VISION_LLM=").append(visionCount)
                    .append(", ILLEGIBLE=").append(illegibleCount).append("\n");
            report.append("QUALITY GATE   : passed=").append(qualityResult.passed())
                    .append(qualityResult.failureReason() != null ? " | reason=" + qualityResult.failureReason() : "")
                    .append("\n\n");

            if (docType == DocumentType.FIR_CHARGESHEET) {
                report.append(">>> FULL TRANSCRIBED MARKDOWN (IMAGE):\n");
                for (ExtractedPage page : pagesForIndexing) {
                    report.append("[Page ").append(page.pageNumber())
                            .append(" | source=").append(page.extractionSource())
                            .append(" | illegible=").append(page.illegible()).append("]\n");
                    report.append(page.rawText()).append("\n\n");
                }
            } else {
                report.append(">>> FIRST PAGE SNIPPET (PDF):\n");
                if (!pagesForIndexing.isEmpty()) {
                    ExtractedPage first = pagesForIndexing.get(0);
                    report.append("[Page ").append(first.pageNumber())
                            .append(" | source=").append(first.extractionSource()).append("]\n");
                    report.append(snippet(first.rawText(), 800)).append("\n\n");
                }
                if (pagesForIndexing.size() > 1) {
                    ExtractedPage last = pagesForIndexing.get(pagesForIndexing.size() - 1);
                    report.append(">>> LAST PAGE SNIPPET (PDF):\n");
                    report.append("[Page ").append(last.pageNumber())
                            .append(" | source=").append(last.extractionSource()).append("]\n");
                    report.append(snippet(last.rawText(), 800)).append("\n\n");
                }
            }

            DocumentOkfManifest manifest = okfOutput.manifest();
            report.append(">>> DOCUMENT OKF MANIFEST:\n");
            report.append("  executiveGist    : ").append(manifest != null ? manifest.executiveGist() : "").append("\n");
            report.append("  keyEntities      : ").append(manifest != null ? manifest.keyEntities() : List.of()).append("\n");
            report.append("  importantDates   : ").append(manifest != null ? manifest.importantDates() : List.of()).append("\n");
            report.append("  monetaryAmounts  : ").append(manifest != null ? manifest.monetaryAmounts() : List.of()).append("\n");
            report.append("  topicPagePins    : ").append(manifest != null ? manifest.topicPagePins() : Map.of()).append("\n");
            report.append("  extractedFacts==null : ").append(okfOutput.extractedFacts() == null).append("\n");
            if (okfOutput.extractedFacts() != null) {
                report.append("  extractedFacts   : domain=").append(okfOutput.extractedFacts().domain())
                        .append(", claimant=").append(okfOutput.extractedFacts().claimant())
                        .append(", oppositeParties=").append(okfOutput.extractedFacts().oppositeParties())
                        .append(", loss=").append(okfOutput.extractedFacts().estimatedFinancialLoss())
                        .append("\n");
            }
            report.append("\n");

            if (docType == DocumentType.JUDGMENT_PRECEDENT) {
                assertThat(okfOutput.extractedFacts()).isNull();
                assertThat(okfOutput.ruleFacts()).isNull();
            }
            assertThat(pagesForIndexing).isNotEmpty();
        }

        Path reportPath = Paths.get("target/live-ingestion-benchmark.txt");
        Files.createDirectories(reportPath.getParent());
        Files.writeString(reportPath, report.toString(), StandardCharsets.UTF_8);
        System.out.println(report);
    }

    private ChatClient buildExtractionChatClient(String baseUrl, String apiKey, String model) {
        if (apiKey == null || apiKey.isBlank()) {
            return null;
        }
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

    private String snippet(String text, int maxLen) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.length() <= maxLen) return trimmed;
        return trimmed.substring(0, maxLen) + "\n...[truncated " + (trimmed.length() - maxLen) + " chars]";
    }

    private boolean isSupportedDoc(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".pdf")
                || lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".webp");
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
        if (val == null || val.isBlank()) {
            return fallback;
        }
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
}
