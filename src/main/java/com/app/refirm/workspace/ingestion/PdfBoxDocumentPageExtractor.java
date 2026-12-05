package com.app.refirm.workspace.ingestion;

import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Production hybrid page-by-page document extractor.
 * <p>
 * Enforces strict intake validation (0-byte, encrypted, truncated/corrupted PDF, unsupported binaries),
 * skips zero-content and dust-only pages at zero Vision API cost, clamps DPI for oversized sheets,
 * normalizes EXIF orientation on mobile uploads, runs bounded-concurrency Vision OCR with automated
 * 180-degree inverted-page recovery, and normalizes all text to Unicode NFC.
 */
@Component
@Primary
public class PdfBoxDocumentPageExtractor implements DocumentPageExtractor {

    private static final Logger log = LoggerFactory.getLogger(PdfBoxDocumentPageExtractor.class);

    public static final long DEFAULT_MAX_FILE_SIZE_BYTES = 75L * 1024L * 1024L;
    public static final int DEFAULT_MAX_PAGE_COUNT = 500;
    public static final float DEFAULT_OCR_RENDER_DPI = 220f;
    public static final int DEFAULT_MAX_CONCURRENT_OCR = 5;

    private static final int TEXT_PAGE_CHAR_LIMIT = 3000;
    private static final String ILLEGIBLE_MARKER = "[ILLEGIBLE]";

    private static final ExecutorService OCR_EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "pdfbox-vision-ocr");
        thread.setDaemon(true);
        return thread;
    });

    private final OcrQualityGate qualityGate;
    private final PageOcrProvider pageOcrProvider;
    private final long maxFileSizeBytes;
    private final int maxPageCount;
    private final float ocrRenderDpi;
    private final long maxRenderPixels;
    private final double blankInkDensityThreshold;
    private final Semaphore ocrConcurrencyLimiter;
    private final int maxOcrPagesPerDoc;

    @Autowired
    public PdfBoxDocumentPageExtractor(
            OcrQualityGate qualityGate,
            @Nullable PageOcrProvider pageOcrProvider,
            @Value("${refirm.ingestion.max-file-size-bytes:78643200}") long maxFileSizeBytes,
            @Value("${refirm.ingestion.max-page-count:500}") int maxPageCount,
            @Value("${refirm.ingestion.ocr-dpi:220}") float ocrRenderDpi,
            @Value("${refirm.ingestion.max-render-pixels:20000000}") long maxRenderPixels,
            @Value("${refirm.ingestion.blank-ink-density-threshold:0.0015}") double blankInkDensityThreshold,
            @Value("${refirm.ingestion.max-concurrent-ocr:5}") int maxConcurrentOcr,
            @Value("${app.ocr.max-pages-per-doc:150}") int maxOcrPagesPerDoc
    ) {
        this.qualityGate = qualityGate != null ? qualityGate : new OcrQualityGate();
        this.pageOcrProvider = pageOcrProvider;
        this.maxFileSizeBytes = maxFileSizeBytes > 0 ? maxFileSizeBytes : DEFAULT_MAX_FILE_SIZE_BYTES;
        this.maxPageCount = maxPageCount > 0 ? maxPageCount : DEFAULT_MAX_PAGE_COUNT;
        this.ocrRenderDpi = ocrRenderDpi >= 72f ? ocrRenderDpi : DEFAULT_OCR_RENDER_DPI;
        this.maxRenderPixels = maxRenderPixels > 0 ? maxRenderPixels : ImagePreprocessor.DEFAULT_MAX_RENDER_PIXELS;
        this.blankInkDensityThreshold = blankInkDensityThreshold >= 0.0
                ? blankInkDensityThreshold : OcrQualityGate.CONTENT_INK_DENSITY_THRESHOLD;
        this.ocrConcurrencyLimiter = new Semaphore(Math.max(1, maxConcurrentOcr));
        this.maxOcrPagesPerDoc = maxOcrPagesPerDoc > 0 ? maxOcrPagesPerDoc : 150;
    }

    public PdfBoxDocumentPageExtractor(
            OcrQualityGate qualityGate,
            @Nullable PageOcrProvider pageOcrProvider,
            long maxFileSizeBytes,
            int maxPageCount,
            float ocrRenderDpi,
            long maxRenderPixels,
            double blankInkDensityThreshold,
            int maxConcurrentOcr
    ) {
        this(qualityGate, pageOcrProvider, maxFileSizeBytes, maxPageCount, ocrRenderDpi,
                maxRenderPixels, blankInkDensityThreshold, maxConcurrentOcr, 150);
    }

    public PdfBoxDocumentPageExtractor(
            OcrQualityGate qualityGate,
            @Nullable PageOcrProvider pageOcrProvider
    ) {
        this(
                qualityGate,
                pageOcrProvider,
                DEFAULT_MAX_FILE_SIZE_BYTES,
                DEFAULT_MAX_PAGE_COUNT,
                DEFAULT_OCR_RENDER_DPI,
                ImagePreprocessor.DEFAULT_MAX_RENDER_PIXELS,
                OcrQualityGate.CONTENT_INK_DENSITY_THRESHOLD,
                DEFAULT_MAX_CONCURRENT_OCR
        );
    }

    public PdfBoxDocumentPageExtractor() {
        this(new OcrQualityGate(), null);
    }

    @Override
    public List<ExtractedPage> extractPages(String fileName, byte[] fileBytes) {
        DocumentIntakeValidator.DetectedDocument detected = DocumentIntakeValidator.validateAndDetect(
                fileName, fileBytes, maxFileSizeBytes
        );

        return switch (detected.type()) {
            case PDF -> extractPdfPages(fileBytes);
            case IMAGE -> extractImagePage(detected.mimeType(), fileBytes);
            case TEXT -> extractTextPages(fileBytes);
        };
    }

    private List<ExtractedPage> extractImagePage(String mimeType, byte[] fileBytes) {
        ImagePreprocessor.PreparedImage prepared = null;
        try {
            prepared = ImagePreprocessor.prepareStandaloneImage(fileBytes, mimeType);
            if (prepared.inkDensity() >= 0.0 && prepared.inkDensity() < blankInkDensityThreshold) {
                log.debug("Standalone image flagged BLANK_SKIPPED (inkDensity={})", prepared.inkDensity());
                return List.of(blankSkippedPage(1, prepared.inkDensity()));
            }
            if (pageOcrProvider == null || !pageOcrProvider.isAvailable()) {
                log.warn("Image upload received ({}) but PageOcrProvider is unavailable.", mimeType);
                return List.of(illegiblePage(1, prepared.inkDensity(), 0));
            }
            ExtractedPage page = executeOcrWithInvertedRecovery(
                    1,
                    prepared.image(),
                    prepared.encodedBytes(),
                    prepared.mimeType(),
                    prepared.inkDensity(),
                    PageOcrProvider.OcrResolutionHint.HIGH
            );
            return List.of(page);
        } catch (GoogleDocumentAiOcrProvider.QuotaExceededException qee) {
            return List.of(quotaSkippedPage(1, prepared != null ? prepared.inkDensity() : -1.0));
        } catch (IOException e) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "Corrupted or unreadable image file: " + e.getMessage(),
                    e
            );
        } finally {
            if (prepared != null && prepared.image() != null) {
                prepared.image().flush();
            }
        }
    }

    private List<ExtractedPage> extractPdfPages(byte[] fileBytes) {
        try (PDDocument doc = PDDocument.load(new ByteArrayInputStream(fileBytes))) {
            int total = doc.getNumberOfPages();
            if (total <= 0) {
                throw new DocumentExtractionException(
                        IngestionStatus.FAILED_CORRUPTED,
                        "PDF contains zero pages."
                );
            }
            if (total > maxPageCount) {
                throw new DocumentExtractionException(
                        IngestionStatus.FAILED_UNSUPPORTED_FORMAT,
                        String.format("PDF page count (%d) exceeds maximum supported limit (%d).", total, maxPageCount)
                );
            }

            PDFTextStripper stripper = new PDFTextStripper();
            PDFRenderer pdfRenderer = new PDFRenderer(doc);

            ExtractedPage[] orderedResults = new ExtractedPage[total];
            List<CompletableFuture<Void>> pendingOcrTasks = new CopyOnWriteArrayList<>();
            List<PendingBatchOcrCandidate> batchOcrCandidates = new ArrayList<>();
            boolean useBatchPdfOcr = pageOcrProvider instanceof BatchPdfOcrProvider && pageOcrProvider.isAvailable();
            AtomicReference<OcrProviderUnavailableException> fatalOutage = new AtomicReference<>();
            int pagesWithNoContents = 0;

            for (int p = 1; p <= total; p++) {
                if (fatalOutage.get() != null) {
                    break;
                }
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String raw = stripper.getText(doc);
                String normalized = normalizeText(raw);

                PDPage pdPage = doc.getPage(p - 1);
                if (!pdPage.hasContents() && (pdPage.getResources() == null
                        || !pdPage.getResources().getXObjectNames().iterator().hasNext())) {
                    pagesWithNoContents++;
                }

                // Recover AcroForm / annotation text when PDFTextStripper returns sparse text
                if (OcrQualityGate.countAlphanumeric(normalized) < OcrQualityGate.MIN_ALPHANUMERIC_CHARS_PER_DOC) {
                    String formText = normalizeText(PdfPageVisualInspector.extractAnnotationsAndAcroFormText(doc, pdPage));
                    if (!formText.isBlank()) {
                        normalized = normalized.isBlank() ? formText : normalized + "\n" + formText;
                    }
                }

                OcrQualityGate.PageVisualHints visualHints = PdfPageVisualInspector.inspectPageVisuals(pdPage);
                OcrQualityGate.PageQualityResult qualityResult = qualityGate.evaluateSinglePage(p, normalized, visualHints);

                if (qualityResult.verdict() == OcrQualityGate.PageVerdict.CLEAN) {
                    orderedResults[p - 1] = new ExtractedPage(
                            p,
                            qualityResult.cleanText(),
                            ExtractedPage.SOURCE_PDFBOX,
                            false,
                            -1.0,
                            0
                    );
                    continue;
                }

                // Zero-cost skip for empty vector/stream blank pages
                if (normalized.isBlank() && PdfPageVisualInspector.hasNoVisibleContent(pdPage)) {
                    log.debug("Page {}/{} has zero visible content operators/XObjects; marking BLANK_SKIPPED", p, total);
                    orderedResults[p - 1] = blankSkippedPage(p, 0.0);
                    continue;
                }

                final int pageNumber = p;
                final OcrQualityGate.PageQualityResult pageQuality = qualityResult;
                final PageOcrProvider.OcrResolutionHint hint = resolveOcrHint(qualityResult.verdict());

                // Acquire permit BEFORE rendering so bounded in-flight images never spike JVM heap
                acquireOcrPermit();
                BufferedImage renderedImage = null;
                byte[] pngBytes = null;
                double inkDensity = -1.0;
                try {
                    float effectiveDpi = ImagePreprocessor.computeClampedDpi(pdPage, ocrRenderDpi, maxRenderPixels);
                    renderedImage = pdfRenderer.renderImageWithDPI(pageNumber - 1, effectiveDpi, ImageType.RGB);
                    inkDensity = ImagePreprocessor.computeInkDensity(renderedImage);

                    if (inkDensity < blankInkDensityThreshold && qualityResult.cleanText().isBlank()) {
                        log.debug("Page {}/{} inkDensity={} below threshold {}; marking BLANK_SKIPPED",
                                pageNumber, total, inkDensity, blankInkDensityThreshold);
                        orderedResults[pageNumber - 1] = blankSkippedPage(pageNumber, inkDensity);
                        renderedImage.flush();
                        renderedImage = null;
                        ocrConcurrencyLimiter.release();
                        continue;
                    }

                    if (pageOcrProvider == null || !pageOcrProvider.isAvailable()) {
                        orderedResults[pageNumber - 1] = fallbackOrIllegible(pageNumber, pageQuality, inkDensity, 0);
                        renderedImage.flush();
                        renderedImage = null;
                        ocrConcurrencyLimiter.release();
                        continue;
                    }

                    if (useBatchPdfOcr) {
                        batchOcrCandidates.add(new PendingBatchOcrCandidate(pageNumber, pageQuality, inkDensity));
                        renderedImage.flush();
                        renderedImage = null;
                        ocrConcurrencyLimiter.release();
                        continue;
                    }

                    pngBytes = ImagePreprocessor.encodePng(renderedImage);
                } catch (Exception renderEx) {
                    log.warn("Failed to render PDF page {}: {}", pageNumber, renderEx.getClass().getSimpleName());
                    orderedResults[pageNumber - 1] = fallbackOrIllegible(pageNumber, pageQuality, inkDensity, 0);
                    if (renderedImage != null) {
                        renderedImage.flush();
                    }
                    ocrConcurrencyLimiter.release();
                    continue;
                }

                final BufferedImage imageForRetry = renderedImage;
                final byte[] encodedPng = pngBytes;
                final double measuredInk = inkDensity;

                if (fatalOutage.get() != null) {
                    imageForRetry.flush();
                    ocrConcurrencyLimiter.release();
                    break;
                }

                CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                    try {
                        if (fatalOutage.get() != null) {
                            return;
                        }
                        ExtractedPage ocrResult = executeOcrWithInvertedRecovery(
                                pageNumber, imageForRetry, encodedPng, "image/png", measuredInk, hint
                        );
                        if (ocrResult.illegible()) {
                            orderedResults[pageNumber - 1] = fallbackOrIllegible(
                                    pageNumber, pageQuality, measuredInk, ocrResult.ocrRetries()
                            );
                        } else {
                            orderedResults[pageNumber - 1] = ocrResult;
                        }
                    } catch (OcrProviderUnavailableException outage) {
                        fatalOutage.compareAndSet(null, outage);
                        pendingOcrTasks.forEach(task -> task.cancel(false));
                    } catch (Exception e) {
                        log.warn("Per-page OCR isolation caught failure on page {}: {}",
                                pageNumber, e.getClass().getSimpleName());
                        orderedResults[pageNumber - 1] = fallbackOrIllegible(pageNumber, pageQuality, measuredInk, 0);
                    } finally {
                        imageForRetry.flush();
                        ocrConcurrencyLimiter.release();
                    }
                }, OCR_EXECUTOR);

                pendingOcrTasks.add(future);
            }

            if (!batchOcrCandidates.isEmpty() && pageOcrProvider instanceof BatchPdfOcrProvider batchProvider) {
                executeBatchPdfOcr(doc, batchProvider, batchOcrCandidates, orderedResults);
            }

            if (!pendingOcrTasks.isEmpty()) {
                for (CompletableFuture<Void> task : pendingOcrTasks) {
                    try {
                        task.join();
                    } catch (CancellationException | CompletionException ignored) {
                        // Task cancelled or failed fast during outage short-circuit
                    }
                }
            }

            if (fatalOutage.get() != null) {
                throw fatalOutage.get();
            }

            if (pagesWithNoContents == total && allPagesBlankOrIllegible(orderedResults)) {
                throw new DocumentExtractionException(
                        IngestionStatus.FAILED_CORRUPTED,
                        "PDF contains no readable content streams."
                );
            }

            List<ExtractedPage> pages = new ArrayList<>(total);
            for (int i = 0; i < total; i++) {
                pages.add(orderedResults[i] != null ? orderedResults[i] : illegiblePage(i + 1, -1.0, 0));
            }
            return pages;
        } catch (OcrProviderUnavailableException outage) {
            throw outage;
        } catch (DocumentExtractionException dee) {
            throw dee;
        } catch (InvalidPasswordException ipe) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_PASSWORD_PROTECTED,
                    "PDF is password-protected or encrypted; please upload an unlocked PDF.",
                    ipe
            );
        } catch (IOException ioe) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "PDF structure is corrupted or unreadable.",
                    ioe
            );
        } catch (Exception e) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "Failed to parse PDF document: " + e.getClass().getSimpleName(),
                    e
            );
        }
    }

    private ExtractedPage executeOcrWithInvertedRecovery(
            int pageNumber,
            BufferedImage image,
            byte[] encodedBytes,
            String mimeType,
            double inkDensity,
            PageOcrProvider.OcrResolutionHint hint
    ) {
        PageOcrProvider.OcrTranscriptionResult primary = pageOcrProvider.transcribePageWithResult(
                pageNumber, encodedBytes, mimeType, hint
        );
        int totalRetries = primary.retryCount();
        String primaryNormalized = normalizeText(primary.text());

        boolean primaryValid = isReadableTranscription(primaryNormalized)
                && !OcrQualityGate.isRepetitionLoop(primaryNormalized)
                && !OcrQualityGate.isSuspiciouslySparseForInkyPage(primaryNormalized, inkDensity);

        if (primaryValid) {
            return new ExtractedPage(
                    pageNumber,
                    primaryNormalized,
                    ExtractedPage.SOURCE_VISION_LLM,
                    false,
                    inkDensity,
                    totalRetries,
                    primary.modelUsed(),
                    primary.usedFallback()
            );
        }

        // Ink-vs.-Output invariant triggered on a contentful scan -> attempt ONE 180-degree recovery rotation
        if (inkDensity >= blankInkDensityThreshold && image != null) {
            BufferedImage rotated180 = null;
            try {
                log.debug("Page {} triggered Ink-vs.-Output recovery (inkDensity={}); retrying at 180 deg",
                        pageNumber, inkDensity);
                rotated180 = ImagePreprocessor.rotate180(image);
                byte[] rotatedBytes = ImagePreprocessor.encodePng(rotated180);
                PageOcrProvider.OcrTranscriptionResult retry = pageOcrProvider.transcribePageWithResult(
                        pageNumber, rotatedBytes, "image/png", PageOcrProvider.OcrResolutionHint.HIGH
                );
                totalRetries += 1 + retry.retryCount();
                String retryNormalized = normalizeText(retry.text());

                boolean retryValid = isReadableTranscription(retryNormalized)
                        && !OcrQualityGate.isRepetitionLoop(retryNormalized)
                        && !OcrQualityGate.isSuspiciouslySparseForInkyPage(retryNormalized, inkDensity);

                int primaryScore = OcrQualityGate.countAlphanumeric(primaryNormalized);
                int retryScore = OcrQualityGate.countAlphanumeric(retryNormalized);

                if (retryValid && retryScore > primaryScore) {
                    return new ExtractedPage(
                            pageNumber,
                            retryNormalized,
                            ExtractedPage.SOURCE_VISION_LLM,
                            false,
                            inkDensity,
                            totalRetries,
                            retry.modelUsed(),
                            primary.usedFallback() || retry.usedFallback()
                    );
                }
            } catch (OcrProviderUnavailableException outage) {
                throw outage;
            } catch (Exception e) {
                log.warn("180-degree recovery failed on page {}: {}", pageNumber, e.getClass().getSimpleName());
            } finally {
                if (rotated180 != null) {
                    rotated180.flush();
                }
            }
        }

        return illegiblePage(pageNumber, inkDensity, totalRetries);
    }

    private ExtractedPage fallbackOrIllegible(
            int pageNumber,
            OcrQualityGate.PageQualityResult qualityResult,
            double inkDensity,
            int retries
    ) {
        OcrQualityGate.PageVerdict verdict = qualityResult.verdict();
        if ((verdict == OcrQualityGate.PageVerdict.EMBEDDED_IMAGE_OR_STAMP
                || verdict == OcrQualityGate.PageVerdict.DENSE_TABLE_LAYOUT)
                && OcrQualityGate.countAlphanumeric(qualityResult.cleanText()) >= OcrQualityGate.MIN_ALPHANUMERIC_CHARS_PER_DOC) {
            log.debug("Falling back to digital PDFBox text for {} page {}", verdict, pageNumber);
            return new ExtractedPage(
                    pageNumber,
                    qualityResult.cleanText(),
                    ExtractedPage.SOURCE_PDFBOX,
                    false,
                    inkDensity,
                    retries
            );
        }
        return illegiblePage(pageNumber, inkDensity, retries);
    }

    private PageOcrProvider.OcrResolutionHint resolveOcrHint(OcrQualityGate.PageVerdict verdict) {
        if (verdict == OcrQualityGate.PageVerdict.EMBEDDED_IMAGE_OR_STAMP
                || verdict == OcrQualityGate.PageVerdict.DENSE_TABLE_LAYOUT
                || verdict == OcrQualityGate.PageVerdict.LEGACY_FONT_GIBBERISH) {
            return PageOcrProvider.OcrResolutionHint.HIGH;
        }
        return PageOcrProvider.OcrResolutionHint.STANDARD;
    }

    private void acquireOcrPermit() {
        try {
            ocrConcurrencyLimiter.acquire();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "Document OCR interrupted while waiting for concurrency slot.",
                    ie
            );
        }
    }

    private boolean allPagesBlankOrIllegible(ExtractedPage[] results) {
        for (ExtractedPage ep : results) {
            if (ep == null) continue;
            if (!ep.illegible() && !ExtractedPage.SOURCE_BLANK_SKIPPED.equals(ep.extractionSource())) {
                return false;
            }
        }
        return true;
    }

    private List<ExtractedPage> extractTextPages(byte[] fileBytes) {
        String fullText = new String(fileBytes, StandardCharsets.UTF_8);
        List<ExtractedPage> pages = new ArrayList<>();

        if (fullText.contains("---PAGE---") || fullText.contains("---page---")) {
            String[] splits = fullText.split("(?i)---page---");
            int pageNum = 1;
            for (String split : splits) {
                String clean = normalizeText(split);
                if (!clean.isBlank() || splits.length == 1) {
                    pages.add(new ExtractedPage(pageNum++, clean, ExtractedPage.SOURCE_TEXT, false));
                }
            }
        } else if (fullText.length() > TEXT_PAGE_CHAR_LIMIT) {
            int pageNum = 1;
            int start = 0;
            while (start < fullText.length()) {
                int end = Math.min(start + TEXT_PAGE_CHAR_LIMIT, fullText.length());
                String chunk = fullText.substring(start, end);
                pages.add(new ExtractedPage(pageNum++, normalizeText(chunk), ExtractedPage.SOURCE_TEXT, false));
                start = end;
            }
        } else {
            pages.add(new ExtractedPage(1, normalizeText(fullText), ExtractedPage.SOURCE_TEXT, false));
        }

        return pages;
    }

    private ExtractedPage blankSkippedPage(int pageNumber, double inkDensity) {
        return new ExtractedPage(
                pageNumber,
                "[BLANK_PAGE_" + pageNumber + "]",
                ExtractedPage.SOURCE_BLANK_SKIPPED,
                false,
                inkDensity,
                0
        );
    }

    private record PendingBatchOcrCandidate(
            int pageNumber,
            OcrQualityGate.PageQualityResult qualityResult,
            double inkDensity
    ) {}

    private void executeBatchPdfOcr(
            PDDocument doc,
            BatchPdfOcrProvider batchProvider,
            List<PendingBatchOcrCandidate> candidates,
            ExtractedPage[] orderedResults
    ) {
        List<Integer> failedPageNumbers = candidates.stream()
                .map(PendingBatchOcrCandidate::pageNumber)
                .toList();
        BatchPdfOcrProvider.BatchPdfOcrResult batchResult = batchProvider.transcribeFailedPdfPages(
                doc, failedPageNumbers, maxOcrPagesPerDoc
        );
        String modelName = pageOcrProvider != null ? pageOcrProvider.getProviderModelName() : "docai";
        for (PendingBatchOcrCandidate candidate : candidates) {
            int p = candidate.pageNumber();
            if (batchResult.quotaExhaustedPages() != null && batchResult.quotaExhaustedPages().contains(p)) {
                orderedResults[p - 1] = quotaSkippedPage(p, candidate.inkDensity());
                continue;
            }
            String rawText = batchResult.pageTextByOriginalPageNumber() != null
                    ? batchResult.pageTextByOriginalPageNumber().get(p)
                    : null;
            String normalized = normalizeText(rawText);
            boolean readable = isReadableTranscription(normalized)
                    && !OcrQualityGate.isRepetitionLoop(normalized)
                    && !OcrQualityGate.isSuspiciouslySparseForInkyPage(normalized, candidate.inkDensity());
            if (readable) {
                orderedResults[p - 1] = new ExtractedPage(
                        p, normalized, ExtractedPage.SOURCE_DOCAI_OCR, false,
                        candidate.inkDensity(), 0, modelName, false
                );
            } else {
                orderedResults[p - 1] = fallbackOrIllegible(p, candidate.qualityResult(), candidate.inkDensity(), 0);
            }
        }
    }

    private ExtractedPage quotaSkippedPage(int pageNumber, double inkDensity) {
        return new ExtractedPage(
                pageNumber,
                "[OCR_QUOTA_EXCEEDED_PAGE_" + pageNumber + "]",
                ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED,
                true,
                inkDensity,
                0
        );
    }

    private ExtractedPage illegiblePage(int pageNumber, double inkDensity, int retries) {
        return new ExtractedPage(
                pageNumber,
                "[ILLEGIBLE_SCAN_PAGE_" + pageNumber + "]",
                ExtractedPage.SOURCE_ILLEGIBLE,
                true,
                inkDensity,
                retries
        );
    }

    private boolean isReadableTranscription(String transcribed) {
        if (transcribed == null) {
            return false;
        }
        String trimmed = transcribed.trim();
        return !trimmed.isBlank() && !ILLEGIBLE_MARKER.equalsIgnoreCase(trimmed);
    }

    private String normalizeText(String text) {
        if (text == null) return "";
        String cleaned = text.replaceAll("(?m)^[ \\t]+$", "")
                .replaceAll("\\r\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        return Normalizer.normalize(cleaned, Normalizer.Form.NFC);
    }
}
