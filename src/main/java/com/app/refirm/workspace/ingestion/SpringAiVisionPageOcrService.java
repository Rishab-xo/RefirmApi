package com.app.refirm.workspace.ingestion;

import com.app.refirm.workspace.util.JsonFenceSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatusCode;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Spring AI Vision LLM implementation of {@link PageOcrProvider} backed by the dedicated
 * {@code visionChatClient} bean.
 * Performs verbatim multi-script Indian legal document transcription with transient retry
 * backoff, output token caps, and zero PII logging.
 */
@Service
@ConditionalOnProperty(name = "app.ocr.provider", havingValue = "gemini-vision", matchIfMissing = true)
public class SpringAiVisionPageOcrService implements PageOcrProvider {

    private static final Logger log = LoggerFactory.getLogger(SpringAiVisionPageOcrService.class);
    private static final String PLACEHOLDER_KEY = "your_copied_aq_key_here";
    private static final String DEFAULT_VISION_MODEL = "gemini-4-hydrogen";
    private static final String DEFAULT_FALLBACK_MODELS = "gemini-3.5-flash-lite";
    private static final String DEFAULT_REASONING_EFFORT = "low";
    private static final double DEFAULT_OCR_TEMPERATURE = 0.0;
    private static final int DEFAULT_MAX_OUTPUT_TOKENS = 6144;
    private static final int DEFAULT_PRIMARY_MAX_ATTEMPTS = 2;
    private static final int DEFAULT_FALLBACK_MAX_ATTEMPTS = 2;
    private static final int DEFAULT_COOLDOWN_SECONDS = OcrProviderUnavailableException.DEFAULT_RETRY_AFTER_SECONDS;
    private static final long BASE_BACKOFF_MS = 400L;
    private static final long RATE_LIMIT_BASE_BACKOFF_MS = 1200L;

    public static final String VISION_OCR_SYSTEM_PROMPT =
            "You are a verbatim Indian legal document OCR transcriber. Scan the ENTIRE page image including the main body, " +
            "all four page margins, tilted or rotated handwritten margin notes, dashed/solid callout boxes, arrows, " +
            "interlineations, rubber stamps, court seals, and vernacular endorsements. " +
            "Transcribe ALL visible text with 100% literal accuracy, tagging side/margin callouts clearly (e.g., [Margin Note: ...]). " +
            "Format tables as clean Markdown tables. Preserve headings, numbers, case numbers, dates, and initials verbatim. " +
            "Use <del>...</del> and <ins>...</ins> tags STRICTLY AND ONLY when original printed or typed text is visibly crossed out / " +
            "struck through and replaced by a superseding amendment (wrap the struck-through text in <del>...</del> and ONLY the replacement " +
            "amendment in <ins>...</ins>). NEVER wrap normal printed court fields, dates, amounts, or standard handwritten endorsements/margin " +
            "notes in <ins>...</ins> when nothing was crossed out. " +
            "For blacked-out redaction bars, output [REDACTED] and NEVER guess or invent hidden digits or text. " +
            "Preserve all Indian scripts (English, Hindi/Devanagari, Marathi, Kannada, Tamil, Telugu, Malayalam, Gujarati, Bengali, etc.) " +
            "verbatim in their original Unicode script—NEVER translate, transliterate, or auto-correct spellings. " +
            "Do NOT summarize or wrap your output in markdown code fences. " +
            "If any specific word or digit is unreadable, output [ILLEGIBLE] in its place. " +
            "If the entire page is blank or completely unreadable, output only [ILLEGIBLE].";

    private final ChatClient visionChatClient;
    private final String geminiApiKey;
    private final boolean enforceApiKeyCheck;
    private final String visionModelName;
    private final List<String> modelChain;
    private final double ocrTemperature;
    private final int maxOutputTokens;
    private final String reasoningEffort;
    private final int primaryMaxAttempts;
    private final int fallbackMaxAttempts;
    private final int circuitCooldownSeconds;
    private final ConcurrentHashMap<String, Instant> modelCooldownUntil = new ConcurrentHashMap<>();

    @Autowired
    public SpringAiVisionPageOcrService(
            @Qualifier("visionChatClient") @Nullable ChatClient visionChatClient,
            @Value("${app.ai.gemini.api-key:}") String geminiApiKey,
            @Value("${app.ai.gemini.vision-model:gemini-4-hydrogen}") String visionModelName,
            @Value("${app.ai.gemini.vision-fallback-models:gemini-3.5-flash-lite}") String fallbackModelsCsv,
            @Value("${app.ai.gemini.ocr-temperature:0.0}") double ocrTemperature,
            @Value("${app.ai.gemini.ocr-max-output-tokens:6144}") int maxOutputTokens,
            @Value("${app.ai.gemini.ocr-reasoning-effort:low}") String reasoningEffort,
            @Value("${app.ai.gemini.ocr-primary-max-attempts:2}") int primaryMaxAttempts,
            @Value("${app.ai.gemini.ocr-fallback-max-attempts:2}") int fallbackMaxAttempts,
            @Value("${app.ai.gemini.circuit-cooldown-seconds:60}") int circuitCooldownSeconds
    ) {
        this.visionChatClient = visionChatClient;
        this.geminiApiKey = geminiApiKey;
        this.enforceApiKeyCheck = true;
        this.visionModelName = (visionModelName != null && !visionModelName.isBlank())
                ? visionModelName.trim() : DEFAULT_VISION_MODEL;
        this.modelChain = buildModelChain(this.visionModelName, fallbackModelsCsv);
        this.ocrTemperature = ocrTemperature >= 0.0 ? ocrTemperature : DEFAULT_OCR_TEMPERATURE;
        this.maxOutputTokens = maxOutputTokens > 0 ? maxOutputTokens : DEFAULT_MAX_OUTPUT_TOKENS;
        this.reasoningEffort = (reasoningEffort != null && !reasoningEffort.isBlank())
                ? reasoningEffort.trim() : DEFAULT_REASONING_EFFORT;
        this.primaryMaxAttempts = Math.max(1, primaryMaxAttempts);
        this.fallbackMaxAttempts = Math.max(1, fallbackMaxAttempts);
        this.circuitCooldownSeconds = circuitCooldownSeconds > 0 ? circuitCooldownSeconds : DEFAULT_COOLDOWN_SECONDS;
    }

    public SpringAiVisionPageOcrService(
            @Nullable ChatClient visionChatClient,
            String geminiApiKey,
            String visionModelName,
            double ocrTemperature,
            int maxOutputTokens,
            String reasoningEffort,
            int maxRetries
    ) {
        this(
                visionChatClient,
                geminiApiKey,
                visionModelName,
                "",
                ocrTemperature,
                maxOutputTokens,
                reasoningEffort,
                Math.max(1, maxRetries + 1),
                Math.max(1, maxRetries + 1),
                DEFAULT_COOLDOWN_SECONDS
        );
    }

    public SpringAiVisionPageOcrService(
            @Nullable ChatClient visionChatClient,
            String geminiApiKey,
            String visionModelName,
            int maxOutputTokens,
            String reasoningEffort,
            int maxRetries
    ) {
        this(visionChatClient, geminiApiKey, visionModelName, DEFAULT_OCR_TEMPERATURE, maxOutputTokens, reasoningEffort, maxRetries);
    }

    public SpringAiVisionPageOcrService(
            @Nullable ChatClient visionChatClient,
            String geminiApiKey
    ) {
        this(
                visionChatClient,
                geminiApiKey,
                DEFAULT_VISION_MODEL,
                DEFAULT_FALLBACK_MODELS,
                DEFAULT_OCR_TEMPERATURE,
                DEFAULT_MAX_OUTPUT_TOKENS,
                DEFAULT_REASONING_EFFORT,
                DEFAULT_PRIMARY_MAX_ATTEMPTS,
                DEFAULT_FALLBACK_MAX_ATTEMPTS,
                DEFAULT_COOLDOWN_SECONDS
        );
    }

    public SpringAiVisionPageOcrService(ChatClient visionChatClient) {
        this(
                visionChatClient,
                null,
                false,
                DEFAULT_VISION_MODEL,
                DEFAULT_FALLBACK_MODELS,
                DEFAULT_OCR_TEMPERATURE,
                DEFAULT_MAX_OUTPUT_TOKENS,
                DEFAULT_REASONING_EFFORT,
                DEFAULT_PRIMARY_MAX_ATTEMPTS,
                DEFAULT_FALLBACK_MAX_ATTEMPTS,
                DEFAULT_COOLDOWN_SECONDS
        );
    }

    SpringAiVisionPageOcrService(
            @Nullable ChatClient visionChatClient,
            String geminiApiKey,
            boolean enforceApiKeyCheck,
            String visionModelName,
            String fallbackModelsCsv,
            double ocrTemperature,
            int maxOutputTokens,
            String reasoningEffort,
            int primaryMaxAttempts,
            int fallbackMaxAttempts,
            int circuitCooldownSeconds
    ) {
        this.visionChatClient = visionChatClient;
        this.geminiApiKey = geminiApiKey;
        this.enforceApiKeyCheck = enforceApiKeyCheck;
        this.visionModelName = (visionModelName != null && !visionModelName.isBlank())
                ? visionModelName.trim() : DEFAULT_VISION_MODEL;
        this.modelChain = buildModelChain(this.visionModelName, fallbackModelsCsv);
        this.ocrTemperature = ocrTemperature >= 0.0 ? ocrTemperature : DEFAULT_OCR_TEMPERATURE;
        this.maxOutputTokens = maxOutputTokens > 0 ? maxOutputTokens : DEFAULT_MAX_OUTPUT_TOKENS;
        this.reasoningEffort = (reasoningEffort != null && !reasoningEffort.isBlank())
                ? reasoningEffort.trim() : DEFAULT_REASONING_EFFORT;
        this.primaryMaxAttempts = Math.max(1, primaryMaxAttempts);
        this.fallbackMaxAttempts = Math.max(1, fallbackMaxAttempts);
        this.circuitCooldownSeconds = circuitCooldownSeconds > 0 ? circuitCooldownSeconds : DEFAULT_COOLDOWN_SECONDS;
    }

    public String getReasoningEffort() {
        return reasoningEffort;
    }

    public List<String> getConfiguredModelChain() {
        return modelChain;
    }

    void resetCooldowns() {
        modelCooldownUntil.clear();
    }

    Map<String, Instant> getActiveCooldowns() {
        Instant now = Instant.now();
        modelCooldownUntil.entrySet().removeIf(entry -> !now.isBefore(entry.getValue()));
        return Map.copyOf(modelCooldownUntil);
    }

    public boolean isInCooldown(String model) {
        Instant until = modelCooldownUntil.get(model);
        if (until == null) {
            return false;
        }
        if (Instant.now().isBefore(until)) {
            return true;
        }
        modelCooldownUntil.remove(model, until);
        return false;
    }

    private static List<String> buildModelChain(String primaryModel, String fallbackModelsCsv) {
        LinkedHashSet<String> chain = new LinkedHashSet<>();
        if (primaryModel != null && !primaryModel.isBlank()) {
            chain.add(primaryModel.trim());
        }
        if (fallbackModelsCsv != null && !fallbackModelsCsv.isBlank()) {
            Arrays.stream(fallbackModelsCsv.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .forEach(chain::add);
        }
        return List.copyOf(chain);
    }

    @Override
    public boolean isAvailable() {
        if (visionChatClient == null) {
            return false;
        }
        if (!enforceApiKeyCheck) {
            return true;
        }
        return geminiApiKey != null
                && !geminiApiKey.isBlank()
                && !PLACEHOLDER_KEY.equalsIgnoreCase(geminiApiKey.trim());
    }

    @Override
    public String getProviderModelName() {
        return visionModelName;
    }

    @Override
    public String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType) {
        return transcribePageWithResult(pageNumber, imageBytes, mimeType, OcrResolutionHint.STANDARD).text();
    }

    @Override
    public OcrTranscriptionResult transcribePageWithResult(
            int pageNumber,
            byte[] imageBytes,
            String mimeType,
            OcrResolutionHint resolutionHint
    ) {
        if (imageBytes == null || imageBytes.length == 0) {
            log.warn("Empty image bytes supplied for Vision OCR on page {}", pageNumber);
            return new OcrTranscriptionResult("[ILLEGIBLE]", 0);
        }
        if (!isAvailable()) {
            log.warn("Vision OCR client is unavailable or unconfigured; marking page {} as [ILLEGIBLE]", pageNumber);
            return new OcrTranscriptionResult("[ILLEGIBLE]", 0);
        }

        String effectiveMimeType = (mimeType != null && !mimeType.isBlank()) ? mimeType : "image/png";
        MimeType parsedMimeType = MimeTypeUtils.parseMimeType(effectiveMimeType);
        String userInstruction = buildUserInstruction(pageNumber, resolutionHint);

        List<String> attemptedModels = new ArrayList<>();
        int totalRetriesUsed = 0;
        int maxObservedRetryAfterSec = circuitCooldownSeconds;
        Throwable lastTransientCause = null;
        boolean sawTransientOrCooldownFailure = false;

        for (int modelIdx = 0; modelIdx < modelChain.size(); modelIdx++) {
            String candidateModel = modelChain.get(modelIdx);
            boolean isFallback = modelIdx > 0;

            if (isInCooldown(candidateModel)) {
                sawTransientOrCooldownFailure = true;
                attemptedModels.add(candidateModel);
                log.debug("Skipping Vision OCR model '{}' on page {} (active cooldown circuit breaker)",
                        candidateModel, pageNumber);
                continue;
            }

            attemptedModels.add(candidateModel);
            int maxAttemptsForModel = isFallback ? fallbackMaxAttempts : primaryMaxAttempts;
            OpenAiChatOptions options = buildModelOptions(candidateModel);

            for (int attempt = 0; attempt < maxAttemptsForModel; attempt++) {
                try {
                    Media pageMedia = new Media(parsedMimeType, new ByteArrayResource(imageBytes));
                    String response = visionChatClient.prompt()
                            .options(options)
                            .system(VISION_OCR_SYSTEM_PROMPT)
                            .user(userSpec -> userSpec
                                    .text(userInstruction)
                                    .media(pageMedia))
                            .call()
                            .content();

                    modelCooldownUntil.remove(candidateModel);
                    if (response == null || response.isBlank()) {
                        return new OcrTranscriptionResult("[ILLEGIBLE]", totalRetriesUsed, candidateModel, isFallback);
                    }

                    String cleaned = JsonFenceSanitizer.sanitizeMarkdown(response);
                    String normalized = Normalizer.normalize(cleaned, Normalizer.Form.NFC).trim();
                    return new OcrTranscriptionResult(
                            normalized.isBlank() ? "[ILLEGIBLE]" : normalized,
                            totalRetriesUsed,
                            candidateModel,
                            isFallback
                    );
                } catch (Exception e) {
                    String safeStatus = extractSafeStatusLabel(e);
                    if (isNonTransientClientError(e)) {
                        log.warn("Non-transient Vision OCR client error on page {} (model={}, errorType={}, status={}); aborting without failover",
                                pageNumber, candidateModel, e.getClass().getSimpleName(), safeStatus);
                        return new OcrTranscriptionResult("[ILLEGIBLE]", totalRetriesUsed, candidateModel, isFallback);
                    }

                    if (isTransientFailure(e)) {
                        sawTransientOrCooldownFailure = true;
                        lastTransientCause = e;
                        long retryAfterMs = extractRetryAfterMs(e);
                        if (retryAfterMs > 0) {
                            maxObservedRetryAfterSec = Math.max(maxObservedRetryAfterSec, (int) Math.ceil(retryAfterMs / 1000.0));
                        }

                        if (attempt + 1 < maxAttemptsForModel) {
                            totalRetriesUsed++;
                            long delayMs = computeBackoffMs(attempt, e);
                            log.warn("Transient Vision OCR error on page {} (model={}, attempt {}/{}, type={}, status={}); retrying in {} ms",
                                    pageNumber, candidateModel, attempt + 1, maxAttemptsForModel, e.getClass().getSimpleName(), safeStatus, delayMs);
                            sleepQuietly(delayMs);
                            continue;
                        }

                        Instant cooldownDeadline = Instant.now().plusSeconds(circuitCooldownSeconds);
                        modelCooldownUntil.put(candidateModel, cooldownDeadline);
                        log.warn("Vision OCR model '{}' tripped {}s circuit cooldown on page {} after {} attempt(s) (type={}, status={})",
                                candidateModel, circuitCooldownSeconds, pageNumber, maxAttemptsForModel, e.getClass().getSimpleName(), safeStatus);
                        break;
                    }

                    log.warn("Unexpected Vision OCR failure on page {} (model={}, retries={}, errorType={}, status={})",
                            pageNumber, candidateModel, totalRetriesUsed, e.getClass().getSimpleName(), safeStatus);
                    return new OcrTranscriptionResult("[ILLEGIBLE]", totalRetriesUsed, candidateModel, isFallback);
                }
            }
        }

        if (sawTransientOrCooldownFailure) {
            throw new OcrProviderUnavailableException(
                    attemptedModels,
                    maxObservedRetryAfterSec,
                    "All configured Vision OCR providers temporarily unavailable (attemptedModels=" + attemptedModels + ")",
                    lastTransientCause
            );
        }

        return new OcrTranscriptionResult("[ILLEGIBLE]", totalRetriesUsed, visionModelName, false);
    }

    private OpenAiChatOptions buildModelOptions(String modelName) {
        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                .model(modelName)
                .temperature(ocrTemperature)
                .maxTokens(maxOutputTokens);
        if (!reasoningEffort.isBlank()) {
            optionsBuilder.reasoningEffort(reasoningEffort);
        }
        return optionsBuilder.build();
    }

    private String buildUserInstruction(int pageNumber, OcrResolutionHint resolutionHint) {
        if (resolutionHint == OcrResolutionHint.HIGH) {
            return "Transcribe page " + pageNumber + " verbatim at maximum precision. Inspect all four margins, tilted callout boxes, " +
                    "handwritten notes, rubber stamps, and faint carbon/thermal characters carefully.";
        }
        return "Transcribe page " + pageNumber + " verbatim, including all margins, callout boxes, stamps, and handwritten notes.";
    }

    public static boolean isNonTransientClientError(Throwable t) {
        Throwable cursor = t;
        while (cursor != null) {
            if (cursor instanceof HttpStatusCodeException httpEx) {
                int raw = httpEx.getStatusCode().value();
                return raw == 400 || raw == 401 || raw == 403;
            }
            String msg = cursor.getMessage();
            if (msg != null && !hasTransientIndicator(msg)) {
                String lower = msg.toLowerCase();
                if (msg.matches("(?s).*\\b(400|401|403)\\b.*")
                        || lower.contains("unauthorized")
                        || lower.contains("permission_denied")
                        || lower.contains("invalid_argument")
                        || lower.contains("api key not valid")) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    public static boolean isTransientFailure(Throwable t) {
        if (isNonTransientClientError(t)) {
            return false;
        }
        Throwable cursor = t;
        while (cursor != null) {
            if (cursor instanceof HttpStatusCodeException httpEx) {
                int raw = httpEx.getStatusCode().value();
                return raw == 429 || raw == 502 || raw == 503 || raw == 504;
            }
            if (cursor instanceof org.springframework.ai.retry.TransientAiException
                    || cursor instanceof ResourceAccessException
                    || cursor instanceof SocketTimeoutException) {
                return true;
            }
            if (hasTransientIndicator(cursor.getMessage())) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static boolean hasTransientIndicator(String msg) {
        if (msg == null || msg.isBlank()) {
            return false;
        }
        String lower = msg.toLowerCase();
        return msg.matches("(?s).*\\b(429|502|503|504)\\b.*")
                || lower.contains("rate limit")
                || lower.contains("resource_exhausted")
                || lower.contains("quota")
                || lower.contains("timeout")
                || lower.contains("unavailable")
                || lower.contains("overloaded");
    }

    private static String extractSafeStatusLabel(Throwable t) {
        Throwable cursor = t;
        while (cursor != null) {
            if (cursor instanceof HttpStatusCodeException httpEx) {
                return "HTTP_" + httpEx.getStatusCode().value();
            }
            String msg = cursor.getMessage();
            if (msg != null) {
                for (String code : List.of("429", "503", "502", "504", "400", "401", "403", "404")) {
                    if (msg.matches("(?s).*\\b" + code + "\\b.*")) {
                        return "HTTP_" + code;
                    }
                }
                String lower = msg.toLowerCase();
                if (lower.contains("resource_exhausted") || lower.contains("quota")) {
                    return "RESOURCE_EXHAUSTED";
                }
                if (lower.contains("timeout")) {
                    return "TIMEOUT";
                }
            }
            cursor = cursor.getCause();
        }
        return "UNKNOWN";
    }

    private long computeBackoffMs(int attempt, Throwable cause) {
        long retryAfterMs = extractRetryAfterMs(cause);
        if (retryAfterMs > 0) {
            return Math.min(retryAfterMs, 15_000L);
        }
        long base = isRateLimitError(cause) ? RATE_LIMIT_BASE_BACKOFF_MS : BASE_BACKOFF_MS;
        long exp = base * (1L << Math.min(attempt, 3));
        long jitter = ThreadLocalRandom.current().nextLong(50L, 250L);
        return exp + jitter;
    }

    private static boolean isRateLimitError(Throwable t) {
        Throwable cursor = t;
        while (cursor != null) {
            if (cursor instanceof HttpStatusCodeException httpEx && httpEx.getStatusCode().value() == 429) {
                return true;
            }
            String msg = cursor.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase();
                if (lower.contains("429") || lower.contains("rate limit") || lower.contains("resource_exhausted")) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static long extractRetryAfterMs(Throwable t) {
        Throwable cursor = t;
        while (cursor != null) {
            if (cursor instanceof HttpStatusCodeException httpEx && httpEx.getResponseHeaders() != null) {
                String retryAfter = httpEx.getResponseHeaders().getFirst("Retry-After");
                if (retryAfter != null && !retryAfter.isBlank()) {
                    try {
                        return Long.parseLong(retryAfter.trim()) * 1000L;
                    } catch (NumberFormatException ignored) {}
                }
            }
            cursor = cursor.getCause();
        }
        return -1L;
    }

    private void sleepQuietly(long delayMs) {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
