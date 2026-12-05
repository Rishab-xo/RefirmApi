package com.app.refirm.workspace.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Lightweight Google Cloud Document AI Enterprise Document OCR provider over REST v1
 * ({@link RestClient} + {@code google-auth-library-oauth2-http}) — no heavy gRPC/Netty SDK.
 * <p>
 * Slices ONLY PDFBox-failed scanned pages into {@code <= 15}-page sub-PDFs ({@code <= 20 MB})
 * starting at page 1 with {@code imagelessMode = true} and strictly zero paid premiumFeatures,
 * atomically reserving pages against {@link OcrQuotaLedgerService} and refunding on HTTP failure.
 */
@Service
@ConditionalOnProperty(name = "app.ocr.provider", havingValue = "google-docai")
public class GoogleDocumentAiOcrProvider implements PageOcrProvider, BatchPdfOcrProvider {

    private static final Logger log = LoggerFactory.getLogger(GoogleDocumentAiOcrProvider.class);
    public static final String PROVIDER_KEY = "google-docai";
    public static final int MAX_SYNC_PAGES_PER_REQUEST = 15;
    public static final int MAX_SUB_PDF_BYTES = 20 * 1024 * 1024;
    private static final String CLOUD_PLATFORM_SCOPE = "https://www.googleapis.com/auth/cloud-platform";

    private final String projectId;
    private final String location;
    private final String processorId;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final OcrQuotaLedgerService quotaLedgerService;
    private final Supplier<String> accessTokenSupplier;

    private volatile GoogleCredentials cachedCredentials;

    @Autowired
    public GoogleDocumentAiOcrProvider(
            @Value("${app.ocr.docai.project-id:}") String projectId,
            @Value("${app.ocr.docai.location:us}") String location,
            @Value("${app.ocr.docai.processor-id:}") String processorId,
            ObjectMapper objectMapper,
            OcrQuotaLedgerService quotaLedgerService
    ) {
        this(
                projectId,
                location,
                processorId,
                RestClient.create(),
                objectMapper,
                quotaLedgerService,
                null
        );
    }

    public GoogleDocumentAiOcrProvider(
            String projectId,
            String location,
            String processorId,
            RestClient restClient,
            ObjectMapper objectMapper,
            OcrQuotaLedgerService quotaLedgerService,
            Supplier<String> accessTokenSupplier
    ) {
        this.projectId = projectId != null ? projectId.trim() : "";
        this.location = (location != null && !location.isBlank()) ? location.trim() : "us";
        this.processorId = processorId != null ? processorId.trim() : "";
        this.restClient = restClient != null ? restClient : RestClient.create();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.quotaLedgerService = quotaLedgerService;
        this.accessTokenSupplier = accessTokenSupplier;
    }

    @Override
    public boolean isAvailable() {
        return !projectId.isBlank() && !location.isBlank() && !processorId.isBlank();
    }

    @Override
    public String getProviderModelName() {
        return PROVIDER_KEY;
    }

    @Override
    public String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType) {
        return transcribePageWithResult(pageNumber, imageBytes, mimeType, OcrResolutionHint.HIGH).text();
    }

    @Override
    public OcrTranscriptionResult transcribePageWithResult(
            int pageNumber,
            byte[] imageBytes,
            String mimeType,
            OcrResolutionHint resolutionHint
    ) {
        if (!isAvailable() || imageBytes == null || imageBytes.length == 0) {
            return new OcrTranscriptionResult("[ILLEGIBLE]", 0, PROVIDER_KEY, false);
        }

        boolean reserved = quotaLedgerService == null || quotaLedgerService.tryReservePages(PROVIDER_KEY, 1);
        if (!reserved) {
            throw new QuotaExceededException("Monthly OCR page quota reached for provider " + PROVIDER_KEY);
        }

        try {
            String normalizedMime = (mimeType != null && !mimeType.isBlank()) ? mimeType : "image/png";
            String responseJson = callProcessEndpoint(imageBytes, normalizedMime, false);
            List<String> pagesText = extractPagesTextFromResponse(responseJson, 1);
            String pageText = pagesText.isEmpty() ? "" : pagesText.get(0);
            return new OcrTranscriptionResult(
                    pageText.isBlank() ? "[ILLEGIBLE]" : pageText,
                    0,
                    PROVIDER_KEY,
                    false
            );
        } catch (Exception e) {
            if (quotaLedgerService != null) {
                quotaLedgerService.refundPages(PROVIDER_KEY, 1);
            }
            throw new OcrProviderUnavailableException(
                    List.of(PROVIDER_KEY),
                    60,
                    "Google Document AI OCR request failed: " + e.getMessage(),
                    e
            );
        }
    }

    @Override
    public BatchPdfOcrResult transcribeFailedPdfPages(
            PDDocument sourcePdf,
            List<Integer> failedPageNumbers,
            int maxPagesForDoc
    ) {
        Map<Integer, String> textByOriginalPage = new LinkedHashMap<>();
        Set<Integer> quotaExhaustedPages = new LinkedHashSet<>();
        boolean quotaExceeded = false;

        if (sourcePdf == null || failedPageNumbers == null || failedPageNumbers.isEmpty() || !isAvailable()) {
            return new BatchPdfOcrResult(textByOriginalPage, quotaExhaustedPages, false);
        }

        int docBudget = maxPagesForDoc > 0 ? maxPagesForDoc : Integer.MAX_VALUE;
        List<Integer> eligiblePages = new ArrayList<>();
        for (int i = 0; i < failedPageNumbers.size(); i++) {
            Integer pageNum = failedPageNumbers.get(i);
            if (pageNum == null || pageNum < 1 || pageNum > sourcePdf.getNumberOfPages()) {
                continue;
            }
            if (eligiblePages.size() < docBudget) {
                eligiblePages.add(pageNum);
            } else {
                quotaExhaustedPages.add(pageNum);
                quotaExceeded = true;
            }
        }

        int cursor = 0;
        while (cursor < eligiblePages.size()) {
            int end = Math.min(cursor + MAX_SYNC_PAGES_PER_REQUEST, eligiblePages.size());
            List<Integer> candidateChunk = new ArrayList<>(eligiblePages.subList(cursor, end));

            byte[] subPdfBytes;
            try {
                // Shrink chunk until encoded sub-PDF stays under MAX_SUB_PDF_BYTES (20 MB)
                subPdfBytes = buildSubPdfBytes(sourcePdf, candidateChunk);
                while (subPdfBytes.length > MAX_SUB_PDF_BYTES && candidateChunk.size() > 1) {
                    int half = Math.max(1, candidateChunk.size() / 2);
                    candidateChunk = new ArrayList<>(candidateChunk.subList(0, half));
                    subPdfBytes = buildSubPdfBytes(sourcePdf, candidateChunk);
                }
            } catch (IOException e) {
                log.warn("Failed to slice sub-PDF for pages {}: {}", candidateChunk, e.getMessage());
                cursor += candidateChunk.size();
                continue;
            }

            int requestedCount = candidateChunk.size();
            int reserved = quotaLedgerService != null
                    ? quotaLedgerService.reserveUpTo(PROVIDER_KEY, requestedCount)
                    : requestedCount;

            if (reserved <= 0) {
                quotaExceeded = true;
                for (int rem = cursor; rem < eligiblePages.size(); rem++) {
                    quotaExhaustedPages.add(eligiblePages.get(rem));
                }
                break;
            }

            if (reserved < requestedCount) {
                quotaExceeded = true;
                for (int k = reserved; k < candidateChunk.size(); k++) {
                    quotaExhaustedPages.add(candidateChunk.get(k));
                }
                candidateChunk = new ArrayList<>(candidateChunk.subList(0, reserved));
                try {
                    subPdfBytes = buildSubPdfBytes(sourcePdf, candidateChunk);
                } catch (IOException e) {
                    if (quotaLedgerService != null) {
                        quotaLedgerService.refundPages(PROVIDER_KEY, reserved);
                    }
                    log.warn("Failed to rebuild trimmed sub-PDF for pages {}: {}", candidateChunk, e.getMessage());
                    for (int rem = cursor + reserved; rem < eligiblePages.size(); rem++) {
                        quotaExhaustedPages.add(eligiblePages.get(rem));
                    }
                    break;
                }
            }

            try {
                String responseJson = callProcessEndpoint(subPdfBytes, "application/pdf", true);
                List<String> extracted = extractPagesTextFromResponse(responseJson, candidateChunk.size());
                for (int i = 0; i < candidateChunk.size(); i++) {
                    String txt = i < extracted.size() ? extracted.get(i) : "";
                    textByOriginalPage.put(candidateChunk.get(i), txt);
                }
            } catch (Exception e) {
                if (quotaLedgerService != null) {
                    quotaLedgerService.refundPages(PROVIDER_KEY, reserved);
                }
                if (textByOriginalPage.isEmpty()) {
                    throw new OcrProviderUnavailableException(
                            List.of(PROVIDER_KEY),
                            60,
                            "Google Document AI batch OCR failed: " + e.getMessage(),
                            e
                    );
                }
                log.warn("Google Document AI batch failed mid-document on pages {}; preserving {} already OCR'd pages: {}",
                        candidateChunk, textByOriginalPage.size(), e.getMessage());
            }

            cursor += requestedCount;
            if (reserved < requestedCount) {
                for (int rem = cursor; rem < eligiblePages.size(); rem++) {
                    quotaExhaustedPages.add(eligiblePages.get(rem));
                }
                break;
            }
        }

        return new BatchPdfOcrResult(textByOriginalPage, quotaExhaustedPages, quotaExceeded);
    }

    byte[] buildSubPdfBytes(PDDocument sourcePdf, List<Integer> pageNumbers) throws IOException {
        try (PDDocument slice = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int pageNum : pageNumbers) {
                PDPage srcPage = sourcePdf.getPage(pageNum - 1);
                slice.importPage(srcPage);
            }
            slice.save(out);
            return out.toByteArray();
        }
    }

    List<String> extractPagesTextFromResponse(String jsonBody, int expectedPages) throws IOException {
        if (jsonBody == null || jsonBody.isBlank()) {
            return List.of();
        }
        JsonNode root = objectMapper.readTree(jsonBody);
        JsonNode docNode = root.path("document");
        String fullText = docNode.path("text").asText("");
        JsonNode pagesNode = docNode.path("pages");

        List<String> result = new ArrayList<>(expectedPages);
        if (!pagesNode.isArray() || pagesNode.isEmpty()) {
            if (!fullText.isBlank() && expectedPages == 1) {
                result.add(normalizeText(fullText));
            }
            return result;
        }

        for (JsonNode pageNode : pagesNode) {
            JsonNode segments = pageNode.path("layout").path("textAnchor").path("textSegments");
            StringBuilder sb = new StringBuilder();
            if (segments.isArray()) {
                for (JsonNode seg : segments) {
                    int start = parseIndex(seg.path("startIndex"), 0);
                    int end = parseIndex(seg.path("endIndex"), start);
                    if (end > start && start < fullText.length()) {
                        sb.append(fullText, Math.max(0, start), Math.min(fullText.length(), end));
                    }
                }
            }
            result.add(normalizeText(sb.toString()));
        }
        return result;
    }

    private String callProcessEndpoint(byte[] payloadBytes, String mimeType, boolean isPdf) throws IOException {
        String url = String.format(
                "https://%s-documentai.googleapis.com/v1/projects/%s/locations/%s/processors/%s:process",
                location, projectId, location, processorId
        );
        String token = resolveAccessToken();
        String base64 = Base64.getEncoder().encodeToString(payloadBytes);

        Map<String, Object> rawDocument = new LinkedHashMap<>();
        rawDocument.put("content", base64);
        rawDocument.put("mimeType", mimeType);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rawDocument", rawDocument);
        if (isPdf) {
            body.put("imagelessMode", true);
        }

        return restClient.post()
                .uri(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);
    }

    private String resolveAccessToken() throws IOException {
        if (accessTokenSupplier != null) {
            return accessTokenSupplier.get();
        }
        if (cachedCredentials == null) {
            synchronized (this) {
                if (cachedCredentials == null) {
                    cachedCredentials = GoogleCredentials.getApplicationDefault()
                            .createScoped(CLOUD_PLATFORM_SCOPE);
                }
            }
        }
        cachedCredentials.refreshIfExpired();
        AccessToken token = cachedCredentials.getAccessToken();
        if (token == null || token.getTokenValue() == null || token.getTokenValue().isBlank()) {
            throw new IllegalStateException("Failed to obtain Google OAuth2 access token from ADC.");
        }
        return token.getTokenValue();
    }

    private int parseIndex(JsonNode node, int defaultVal) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return defaultVal;
        }
        if (node.isNumber()) {
            return node.asInt(defaultVal);
        }
        String text = node.asText("");
        if (text.isBlank()) {
            return defaultVal;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException ignored) {
            return defaultVal;
        }
    }

    private String normalizeText(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replaceAll("(?m)^[ \\t]+$", "")
                .replaceAll("\\r\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        return Normalizer.normalize(cleaned, Normalizer.Form.NFC);
    }

    public static class QuotaExceededException extends RuntimeException {
        public QuotaExceededException(String message) {
            super(message);
        }
    }
}
