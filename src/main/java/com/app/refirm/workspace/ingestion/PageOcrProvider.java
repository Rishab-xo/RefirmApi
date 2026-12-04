package com.app.refirm.workspace.ingestion;

/**
 * Vendor-agnostic provider interface for Vision-based Optical Character Recognition on rendered PDF pages
 * or uploaded document images.
 */
@FunctionalInterface
public interface PageOcrProvider {

    enum OcrResolutionHint {
        STANDARD,
        HIGH
    }

    record OcrTranscriptionResult(
            String text,
            int retryCount,
            String modelUsed,
            boolean usedFallback
    ) {
        public OcrTranscriptionResult(String text, int retryCount) {
            this(text, retryCount, null, false);
        }
    }

    /**
     * Transcribes a single page image verbatim (preserving English and Indian regional scripts).
     *
     * @param pageNumber 1-based page number
     * @param imageBytes binary image payload (PNG, JPEG, WEBP)
     * @param mimeType   MIME type of the image (e.g., "image/png", "image/jpeg")
     * @return verbatim transcription text, or "[ILLEGIBLE]" if blank/unreadable
     */
    String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType);

    /**
     * Transcribes a single page image with an optional resolution hint and returns retry telemetry.
     */
    default OcrTranscriptionResult transcribePageWithResult(
            int pageNumber,
            byte[] imageBytes,
            String mimeType,
            OcrResolutionHint resolutionHint
    ) {
        return new OcrTranscriptionResult(transcribePageImage(pageNumber, imageBytes, mimeType), 0);
    }

    /**
     * Indicates whether the underlying Vision LLM client and credentials are configured.
     */
    default boolean isAvailable() {
        return true;
    }

    /**
     * Returns the configured OCR model identifier for PII-safe observability telemetry.
     */
    default String getProviderModelName() {
        return "unknown";
    }
}
