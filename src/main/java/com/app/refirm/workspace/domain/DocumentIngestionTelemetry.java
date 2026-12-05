package com.app.refirm.workspace.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * PII-safe per-document ingestion observability and cost telemetry record.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DocumentIngestionTelemetry(
        int pdfboxPages,
        int visionOcrPages,
        int blankSkippedPages,
        int illegiblePages,
        int ocrRetries,
        String ocrModel,
        long ingestionDurationMs,
        List<String> actualModelsUsed,
        int fallbackCount,
        boolean usedFallbackOcr,
        List<Integer> illegiblePageNumbers,
        List<Integer> partialIllegiblePageNumbers,
        List<Integer> redactedPageNumbers,
        boolean ocrQuotaExceeded,
        List<String> warnings
) {
    public DocumentIngestionTelemetry {
        actualModelsUsed = actualModelsUsed != null ? List.copyOf(actualModelsUsed) : List.of();
        fallbackCount = Math.max(0, fallbackCount);
        illegiblePageNumbers = normalizeSortedPageNumbers(illegiblePageNumbers);
        partialIllegiblePageNumbers = normalizeSortedPageNumbers(partialIllegiblePageNumbers);
        redactedPageNumbers = normalizeSortedPageNumbers(redactedPageNumbers);
        warnings = warnings != null ? List.copyOf(warnings) : List.of();
    }

    public DocumentIngestionTelemetry(
            int pdfboxPages,
            int visionOcrPages,
            int blankSkippedPages,
            int illegiblePages,
            int ocrRetries,
            String ocrModel,
            long ingestionDurationMs,
            List<String> actualModelsUsed,
            int fallbackCount,
            boolean usedFallbackOcr,
            List<Integer> illegiblePageNumbers,
            List<Integer> partialIllegiblePageNumbers,
            List<Integer> redactedPageNumbers
    ) {
        this(pdfboxPages, visionOcrPages, blankSkippedPages, illegiblePages, ocrRetries,
                ocrModel, ingestionDurationMs, actualModelsUsed, fallbackCount, usedFallbackOcr,
                illegiblePageNumbers, partialIllegiblePageNumbers, redactedPageNumbers, false, List.of());
    }

    public DocumentIngestionTelemetry(
            int pdfboxPages,
            int visionOcrPages,
            int blankSkippedPages,
            int illegiblePages,
            int ocrRetries,
            String ocrModel,
            long ingestionDurationMs,
            List<String> actualModelsUsed,
            int fallbackCount,
            boolean usedFallbackOcr
    ) {
        this(pdfboxPages, visionOcrPages, blankSkippedPages, illegiblePages, ocrRetries,
                ocrModel, ingestionDurationMs, actualModelsUsed, fallbackCount, usedFallbackOcr,
                List.of(), List.of(), List.of());
    }

    public DocumentIngestionTelemetry(
            int pdfboxPages,
            int visionOcrPages,
            int blankSkippedPages,
            int illegiblePages,
            int ocrRetries,
            String ocrModel,
            long ingestionDurationMs
    ) {
        this(pdfboxPages, visionOcrPages, blankSkippedPages, illegiblePages, ocrRetries,
                ocrModel, ingestionDurationMs, List.of(), 0, false,
                List.of(), List.of(), List.of());
    }

    public static DocumentIngestionTelemetry empty() {
        return new DocumentIngestionTelemetry(
                0, 0, 0, 0, 0, "none", 0L, List.of(), 0, false,
                List.of(), List.of(), List.of()
        );
    }

    private static List<Integer> normalizeSortedPageNumbers(List<Integer> pages) {
        if (pages == null || pages.isEmpty()) {
            return List.of();
        }
        return pages.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
    }
}
