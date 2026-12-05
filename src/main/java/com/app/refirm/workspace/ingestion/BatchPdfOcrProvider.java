package com.app.refirm.workspace.ingestion;

import org.apache.pdfbox.pdmodel.PDDocument;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Optional capability interface for OCR providers (such as Google Cloud Document AI)
 * that can transcribe batched sub-PDFs of scanned pages in a single synchronous request
 * rather than rendering one raster image per page.
 */
public interface BatchPdfOcrProvider {

    record BatchPdfOcrResult(
            Map<Integer, String> pageTextByOriginalPageNumber,
            Set<Integer> quotaExhaustedPages,
            boolean quotaExceeded
    ) {}

    /**
     * Transcribes only the failed/scanned 1-based page numbers from {@code sourcePdf},
     * up to {@code maxPagesForDoc}, returning per-page extracted text mapped back to the
     * original 1-based PDF page numbers plus any pages skipped due to quota caps.
     */
    BatchPdfOcrResult transcribeFailedPdfPages(
            PDDocument sourcePdf,
            List<Integer> failedPageNumbers,
            int maxPagesForDoc
    );
}
