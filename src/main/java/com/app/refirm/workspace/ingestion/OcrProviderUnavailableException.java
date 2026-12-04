package com.app.refirm.workspace.ingestion;

import java.util.List;

/**
 * Typed runtime exception thrown when the primary Vision OCR model and all configured
 * fallback models fail due to upstream transient outage (e.g., HTTP 503/429/timeout)
 * or are inside active cooldown circuit breaker windows.
 * <p>
 * Diagnostic message and metadata are strictly PII-safe (zero document text or party data).
 */
public class OcrProviderUnavailableException extends RuntimeException {

    public static final int DEFAULT_RETRY_AFTER_SECONDS = 60;

    private final List<String> attemptedModels;
    private final int retryAfterSeconds;

    public OcrProviderUnavailableException(
            List<String> attemptedModels,
            int retryAfterSeconds,
            String message
    ) {
        super(sanitizeMessage(message));
        this.attemptedModels = attemptedModels != null ? List.copyOf(attemptedModels) : List.of();
        this.retryAfterSeconds = retryAfterSeconds > 0 ? retryAfterSeconds : DEFAULT_RETRY_AFTER_SECONDS;
    }

    public OcrProviderUnavailableException(
            List<String> attemptedModels,
            int retryAfterSeconds,
            String message,
            Throwable cause
    ) {
        super(sanitizeMessage(message), cause);
        this.attemptedModels = attemptedModels != null ? List.copyOf(attemptedModels) : List.of();
        this.retryAfterSeconds = retryAfterSeconds > 0 ? retryAfterSeconds : DEFAULT_RETRY_AFTER_SECONDS;
    }

    public List<String> getAttemptedModels() {
        return attemptedModels;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    private static String sanitizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "All configured Vision OCR providers are temporarily unavailable.";
        }
        return message.trim();
    }
}
