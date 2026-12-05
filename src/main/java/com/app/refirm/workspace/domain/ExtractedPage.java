package com.app.refirm.workspace.domain;

/**
 * 1-based page number, raw extracted text, extraction source, legibility flag,
 * measured raster ink density (when rendered), and OCR retry count.
 */
public record ExtractedPage(
        int pageNumber,
        String rawText,
        String extractionSource,
        boolean illegible,
        double inkDensity,
        int ocrRetries,
        String ocrModelUsed,
        boolean usedFallbackOcr
) {
    public static final String SOURCE_PDFBOX = "PDFBOX";
    public static final String SOURCE_VISION_LLM = "VISION_LLM";
    public static final String SOURCE_DOCAI_OCR = "DOCAI_OCR";
    public static final String SOURCE_TEXT = "TEXT";
    public static final String SOURCE_ILLEGIBLE = "ILLEGIBLE";
    public static final String SOURCE_BLANK_SKIPPED = "BLANK_SKIPPED";
    public static final String SOURCE_OCR_QUOTA_SKIPPED = "OCR_QUOTA_SKIPPED";

    public ExtractedPage {
        rawText = rawText != null ? rawText : "";
        extractionSource = (extractionSource != null && !extractionSource.isBlank())
                ? extractionSource
                : (illegible ? SOURCE_ILLEGIBLE : SOURCE_TEXT);
        ocrRetries = Math.max(0, ocrRetries);
        ocrModelUsed = (ocrModelUsed != null && !ocrModelUsed.isBlank()) ? ocrModelUsed.trim() : null;
    }

    /**
     * Backward-compatible 6-arg constructor defaulting OCR model metadata.
     */
    public ExtractedPage(
            int pageNumber,
            String rawText,
            String extractionSource,
            boolean illegible,
            double inkDensity,
            int ocrRetries
    ) {
        this(pageNumber, rawText, extractionSource, illegible, inkDensity, ocrRetries, null, false);
    }

    /**
     * Backward-compatible 4-arg constructor defaulting ink density to unmeasured (-1.0) and retries to 0.
     */
    public ExtractedPage(int pageNumber, String rawText, String extractionSource, boolean illegible) {
        this(pageNumber, rawText, extractionSource, illegible, -1.0, 0);
    }

    /**
     * Backward-compatible 2-arg constructor defaulting to non-illegible text extraction.
     */
    public ExtractedPage(int pageNumber, String rawText) {
        this(pageNumber, rawText, SOURCE_TEXT, false, -1.0, 0);
    }
}
