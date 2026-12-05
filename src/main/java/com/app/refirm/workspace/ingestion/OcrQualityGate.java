package com.app.refirm.workspace.ingestion;

import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Quality gate validating extracted text at both the individual page level (for hybrid
 * PDFBox vs. Vision LLM routing) and the final document level.
 * <p>
 * Handles Unicode combining marks ({@code \p{M}}) accurately across all Indian regional scripts,
 * preserves {@code BLANK_SKIPPED} pages, enforces the Ink-vs.-Output silent-drop invariant,
 * and rejects pathological VLM repetition loops.
 */
@Component
public class OcrQualityGate {

    public static final int MIN_ALPHANUMERIC_CHARS_PER_DOC = 40;
    public static final int MIN_READABLE_CHARS_PER_PAGE = 20;
    public static final double MIN_ALPHANUMERIC_RATIO = 0.35;
    public static final double SIGNIFICANT_IMAGE_AREA_THRESHOLD = 0.22;
    public static final int HYBRID_TEXT_CHAR_THRESHOLD = 350;
    public static final int DENSE_TABLE_MIN_LINES = 8;
    public static final double DENSE_TABLE_LINE_RATIO = 0.40;
    public static final double CONTENT_INK_DENSITY_THRESHOLD = 0.0015;
    public static final int MIN_INKY_VISION_READABLE_CHARS = MIN_ALPHANUMERIC_CHARS_PER_DOC;
    public static final int MIN_INKY_NON_STUB_CHARS = 120;
    public static final double DEFAULT_MAX_ILLEGIBLE_PAGE_RATIO = 0.10;
    public static final int DEFAULT_SINGLE_PAGE_GRACE_MIN_PAGES = 5;

    private static final Pattern INLINE_ILLEGIBLE_PATTERN = Pattern.compile("\\[ILLEGIBLE\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern INLINE_REDACTED_PATTERN = Pattern.compile("\\[REDACTED\\]", Pattern.CASE_INSENSITIVE);

    private static final Pattern LEGACY_INTRA_WORD_SYMBOL_PATTERN = Pattern.compile(
            "[A-Za-z][;~^{}\\[\\]\\\\`@#][A-Za-z]|[;~^{}\\[\\]\\\\`@#][A-Za-z]|[A-Za-z][~^{}\\[\\]\\\\`@#]"
    );

    private static final Pattern MID_WORD_UPPERCASE_PATTERN = Pattern.compile("[a-z][A-Z]");

    private static final Pattern CORRUPT_OCR_DIGIT_NOISE_PATTERN = Pattern.compile(
            "^[A-Za-z]+[0134578]+[A-Za-z]+$|^[01345][a-z]{2,}$|^[a-z]{2,}[0345]$"
    );

    private static final Pattern ORDINAL_PATTERN = Pattern.compile("^\\d+(?:st|nd|rd|th)$", Pattern.CASE_INSENSITIVE);

    private static final Pattern DATE_LINE_PATTERN = Pattern.compile("\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b");

    private static final Pattern FINANCIAL_LINE_PATTERN = Pattern.compile(
            "(?:(?<!\\d\\.)\\b\\d[\\d,]*\\.\\d{2}\\b(?!\\.\\d)|₹|\\bRs\\.?|\\b(?:DR|CR)\\b)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern FORMATTING_LEADER_PATTERN = Pattern.compile("\\.{3,}|-{3,}|_{3,}");

    private static final Pattern BRACKETED_STUB_LINE_PATTERN = Pattern.compile("^\\[[^\\]\\r\\n]+\\]$");

    private static final Set<String> ENGLISH_STOP_WORDS = Set.of(
            "the", "and", "of", "to", "in", "is", "for", "that", "on", "with", "as", "by",
            "at", "or", "an", "be", "this", "from", "are", "was", "were", "it", "not",
            "has", "have", "had", "but", "they", "their", "which", "will", "shall", "may",
            "no", "under", "act", "section", "court", "order", "date", "amount", "inr", "rs",
            "petition", "appeal", "notice", "vs", "v", "state", "india", "high", "district",
            "party", "complainant", "respondent", "plaintiff", "defendant", "name", "address"
    );

    public enum PageVerdict {
        CLEAN,
        NEEDS_OCR,
        LEGACY_FONT_GIBBERISH,
        EMBEDDED_IMAGE_OR_STAMP,
        DENSE_TABLE_LAYOUT
    }

    public record PageVisualHints(
            boolean hasSignificantImage,
            double maxImageAreaRatio,
            boolean hasInvisibleOcrFont
    ) {
        public static PageVisualHints none() {
            return new PageVisualHints(false, 0.0, false);
        }
    }

    public record PageQualityResult(
            PageVerdict verdict,
            String cleanText,
            String reason
    ) {}

    public record QualityCheckResult(
            boolean passed,
            String failureReason,
            List<ExtractedPage> sanitizedPages,
            IngestionStatus recommendedStatus,
            List<Integer> illegiblePageNumbers,
            List<Integer> partialIllegiblePageNumbers,
            List<Integer> redactedPageNumbers
    ) {
        public QualityCheckResult {
            recommendedStatus = recommendedStatus != null
                    ? recommendedStatus
                    : (passed ? IngestionStatus.READY : IngestionStatus.FAILED_LOW_QUALITY);
            illegiblePageNumbers = illegiblePageNumbers != null ? List.copyOf(illegiblePageNumbers) : List.of();
            partialIllegiblePageNumbers = partialIllegiblePageNumbers != null ? List.copyOf(partialIllegiblePageNumbers) : List.of();
            redactedPageNumbers = redactedPageNumbers != null ? List.copyOf(redactedPageNumbers) : List.of();
        }

        public QualityCheckResult(boolean passed, String failureReason, List<ExtractedPage> sanitizedPages) {
            this(
                    passed,
                    failureReason,
                    sanitizedPages,
                    passed ? IngestionStatus.READY : IngestionStatus.FAILED_LOW_QUALITY,
                    List.of(),
                    List.of(),
                    List.of()
            );
        }
    }

    private final double maxIllegiblePageRatio;
    private final int singlePageGraceMinPages;

    @Autowired
    public OcrQualityGate(
            @Value("${refirm.ingestion.max-illegible-page-ratio:0.10}") double maxIllegiblePageRatio,
            @Value("${refirm.ingestion.single-page-grace-min-pages:5}") int singlePageGraceMinPages
    ) {
        this.maxIllegiblePageRatio = (maxIllegiblePageRatio >= 0.0 && maxIllegiblePageRatio <= 1.0)
                ? maxIllegiblePageRatio
                : DEFAULT_MAX_ILLEGIBLE_PAGE_RATIO;
        this.singlePageGraceMinPages = Math.max(1, singlePageGraceMinPages);
    }

    public OcrQualityGate() {
        this(DEFAULT_MAX_ILLEGIBLE_PAGE_RATIO, DEFAULT_SINGLE_PAGE_GRACE_MIN_PAGES);
    }

    public static boolean containsPartialIllegibleMarker(String text) {
        return text != null && !text.isBlank() && INLINE_ILLEGIBLE_PATTERN.matcher(text).find();
    }

    public static boolean containsRedactedMarker(String text) {
        return text != null && !text.isBlank() && INLINE_REDACTED_PATTERN.matcher(text).find();
    }

    public PageQualityResult evaluateSinglePage(int pageNumber, String rawText) {
        return evaluateSinglePage(pageNumber, rawText, PageVisualHints.none());
    }

    public PageQualityResult evaluateSinglePage(int pageNumber, String rawText, PageVisualHints visualHints) {
        PageVisualHints hints = visualHints != null ? visualHints : PageVisualHints.none();
        String sanitized = sanitizePageText(rawText);

        if (hints.hasInvisibleOcrFont()) {
            return new PageQualityResult(
                    PageVerdict.NEEDS_OCR,
                    sanitized,
                    "Page " + pageNumber + " uses an invisible pre-baked OCR font; routing to Vision OCR"
            );
        }

        if (sanitized.isBlank()) {
            return new PageQualityResult(
                    PageVerdict.NEEDS_OCR,
                    "",
                    "Page " + pageNumber + " has no embedded text"
            );
        }

        if (sanitized.indexOf('\uFFFD') >= 0) {
            return new PageQualityResult(
                    PageVerdict.NEEDS_OCR,
                    sanitized,
                    "Page " + pageNumber + " contains Unicode replacement characters (corrupt encoding)"
            );
        }

        int alphanumeric = countAlphanumeric(sanitized);

        if (alphanumeric < MIN_ALPHANUMERIC_CHARS_PER_DOC) {
            return new PageQualityResult(
                    PageVerdict.NEEDS_OCR,
                    sanitized,
                    String.format("Page %d has insufficient alphanumeric characters (%d < %d)",
                            pageNumber, alphanumeric, MIN_ALPHANUMERIC_CHARS_PER_DOC)
            );
        }

        String ratioSample = FORMATTING_LEADER_PATTERN.matcher(sanitized).replaceAll("");
        TextMetrics ratioMetrics = computeTextMetrics(ratioSample);

        double ratio = ratioMetrics.printable() > 0 ? (double) alphanumeric / ratioMetrics.printable() : 0.0;
        if (ratio < MIN_ALPHANUMERIC_RATIO) {
            return new PageQualityResult(
                    PageVerdict.NEEDS_OCR,
                    sanitized,
                    String.format("Page %d has low alphanumeric density (%.2f < %.2f)",
                            pageNumber, ratio, MIN_ALPHANUMERIC_RATIO)
            );
        }

        if (hasCorruptDigitNoise(sanitized)) {
            return new PageQualityResult(
                    PageVerdict.NEEDS_OCR,
                    sanitized,
                    "Page " + pageNumber + " contains corrupt OCR digit-substitution noise"
            );
        }

        if (isLegacyFontGibberish(sanitized)) {
            return new PageQualityResult(
                    PageVerdict.LEGACY_FONT_GIBBERISH,
                    sanitized,
                    "Page " + pageNumber + " appears to use legacy non-Unicode Hindi encoding (KrutiDev/Chanakya/DevLys)"
            );
        }

        if (hints.maxImageAreaRatio() >= SIGNIFICANT_IMAGE_AREA_THRESHOLD
                || (hints.hasSignificantImage() && alphanumeric < HYBRID_TEXT_CHAR_THRESHOLD)) {
            return new PageQualityResult(
                    PageVerdict.EMBEDDED_IMAGE_OR_STAMP,
                    sanitized,
                    String.format("Page %d contains significant embedded image/stamp (areaRatio=%.2f, chars=%d)",
                            pageNumber, hints.maxImageAreaRatio(), alphanumeric)
            );
        }

        if (hasDenseTabularStructure(sanitized)) {
            return new PageQualityResult(
                    PageVerdict.DENSE_TABLE_LAYOUT,
                    sanitized,
                    "Page " + pageNumber + " contains a dense multi-column financial table layout"
            );
        }

        return new PageQualityResult(PageVerdict.CLEAN, sanitized, null);
    }

    public boolean hasDenseTabularStructure(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }

        String[] rawLines = text.split("\\R");
        List<String> nonBlankLines = new ArrayList<>(rawLines.length);
        int pipeLines = 0;

        for (String line : rawLines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                nonBlankLines.add(trimmed);
                if (trimmed.contains("|")) {
                    pipeLines++;
                }
            }
        }

        if (nonBlankLines.size() < DENSE_TABLE_MIN_LINES || pipeLines >= 2) {
            return false;
        }

        int tabularLines = 0;
        for (String line : nonBlankLines) {
            if (DATE_LINE_PATTERN.matcher(line).find() || FINANCIAL_LINE_PATTERN.matcher(line).find()) {
                tabularLines++;
            }
        }

        double ratio = (double) tabularLines / nonBlankLines.size();
        return ratio >= DENSE_TABLE_LINE_RATIO;
    }

    public boolean hasCorruptDigitNoise(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String[] tokens = text.trim().split("\\s+");
        int wordTokens = 0;
        int corruptTokens = 0;

        for (String rawToken : tokens) {
            String token = rawToken.replaceAll("^[^A-Za-z0-9]+|[^A-Za-z0-9]+$", "");
            if (token.isEmpty()) continue;
            wordTokens++;
            if (token.length() >= 3 && !ORDINAL_PATTERN.matcher(token).matches()
                    && CORRUPT_OCR_DIGIT_NOISE_PATTERN.matcher(token).matches()) {
                corruptTokens++;
            }
        }

        return corruptTokens >= 3
                || (wordTokens >= 4 && corruptTokens >= 2 && ((double) corruptTokens / wordTokens) >= 0.25);
    }

    public boolean isLegacyFontGibberish(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }

        int asciiLetters = 0;
        int nonAsciiLetters = 0;
        int asciiVowels = 0;
        int asciiConsonants = 0;

        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z')) {
                asciiLetters++;
                int lower = Character.toLowerCase(cp);
                if (lower == 'a' || lower == 'e' || lower == 'i' || lower == 'o' || lower == 'u') {
                    asciiVowels++;
                } else {
                    asciiConsonants++;
                }
            } else if (Character.isLetter(cp)) {
                nonAsciiLetters++;
            }
        }

        int totalLetters = asciiLetters + nonAsciiLetters;
        if (totalLetters == 0 || asciiLetters < 20) {
            return false;
        }

        if (nonAsciiLetters >= 5 && ((double) nonAsciiLetters / totalLetters) > 0.10) {
            return false;
        }

        String[] tokens = text.trim().split("\\s+");
        int totalTokens = tokens.length;
        int intraWordSymbolHits = 0;
        int midWordUpperHits = 0;
        int wordCount = 0;
        int stopWordHits = 0;

        for (String token : tokens) {
            if (token.isEmpty()) continue;

            if (LEGACY_INTRA_WORD_SYMBOL_PATTERN.matcher(token).find()) {
                intraWordSymbolHits++;
            }

            Matcher upperMatcher = MID_WORD_UPPERCASE_PATTERN.matcher(token);
            if (upperMatcher.find()) {
                midWordUpperHits++;
            }

            String cleanedWord = token.replaceAll("^[^A-Za-z]+|[^A-Za-z]+$", "").toLowerCase(Locale.ROOT);
            if (!cleanedWord.isEmpty()) {
                wordCount++;
                if (ENGLISH_STOP_WORDS.contains(cleanedWord)) {
                    stopWordHits++;
                }
            }
        }

        if (intraWordSymbolHits >= 3 || (intraWordSymbolHits >= 2 && totalTokens <= 15 && stopWordHits <= 1)) {
            return true;
        }

        double consonantToVowelRatio = asciiVowels > 0 ? (double) asciiConsonants / asciiVowels : asciiConsonants;

        if (wordCount >= 5 && stopWordHits == 0) {
            if (consonantToVowelRatio > 3.0 || midWordUpperHits >= 2 || intraWordSymbolHits >= 2) {
                return true;
            }
        }

        return wordCount >= 15
                && ((double) stopWordHits / wordCount) < 0.05
                && (consonantToVowelRatio > 3.2 || midWordUpperHits >= 5);
    }

    /**
     * Detects pathological VLM repetition loops (e.g., identical long lines repeated &gt;= 6 times
     * or identical 4-word n-grams repeated consecutively &gt;= 8 times).
     */
    public static boolean isRepetitionLoop(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String[] lines = text.split("\\R");
        Map<String, Integer> lineCounts = new HashMap<>();
        int consecutiveIdentical = 1;
        String prevLine = null;
        for (String rawLine : lines) {
            String trimmed = rawLine.trim();
            if (trimmed.length() >= 12) {
                int count = lineCounts.merge(trimmed, 1, Integer::sum);
                if (count >= 6) {
                    return true;
                }
                if (trimmed.equals(prevLine)) {
                    consecutiveIdentical++;
                    if (consecutiveIdentical >= 4) {
                        return true;
                    }
                } else {
                    consecutiveIdentical = 1;
                }
                prevLine = trimmed;
            }
        }

        String[] words = text.trim().split("\\s+");
        if (words.length >= 40) {
            String prevQuad = null;
            int quadRepeat = 1;
            for (int i = 0; i <= words.length - 4; i += 4) {
                String quad = words[i] + " " + words[i + 1] + " " + words[i + 2] + " " + words[i + 3];
                if (quad.equals(prevQuad)) {
                    quadRepeat++;
                    if (quadRepeat >= 8) {
                        return true;
                    }
                } else {
                    quadRepeat = 1;
                }
                prevQuad = quad;
            }
        }
        return false;
    }

    /**
     * Checks the Ink-vs.-Output invariant: a page with real foreground ink density (&gt;= 0.15%)
     * must not return a bracketed stub (&lt; 120 chars) or fewer than {@value #MIN_INKY_VISION_READABLE_CHARS}
     * script characters as valid OCR output.
     */
    public static boolean isSuspiciouslySparseForInkyPage(String text, double inkDensity) {
        if (inkDensity < CONTENT_INK_DENSITY_THRESHOLD) {
            return false;
        }
        if (text == null || text.isBlank()) {
            return true;
        }
        String trimmed = text.trim();
        int scriptChars = countAlphanumeric(trimmed);
        if (scriptChars < MIN_INKY_VISION_READABLE_CHARS) {
            return true;
        }
        return scriptChars < MIN_INKY_NON_STUB_CHARS
                && BRACKETED_STUB_LINE_PATTERN.matcher(trimmed).matches();
    }

    /**
     * Evaluates the final text quality across extracted document pages (after hybrid extraction/OCR).
     * Blank-skipped pages are preserved cleanly; illegible or repetition-loop pages are replaced with
     * {@code [ILLEGIBLE_SCAN_PAGE_X]}.
     */
    public QualityCheckResult evaluate(List<ExtractedPage> pages) {
        if (pages == null || pages.isEmpty()) {
            return new QualityCheckResult(false, "No pages extracted from document", List.of());
        }

        int nonBlankPages = 0;
        int totalReadableAlphanumeric = 0;
        int docTotalAlphanumeric = 0;
        int docTotalPrintable = 0;
        List<ExtractedPage> sanitized = new ArrayList<>(pages.size());
        List<Integer> illegiblePageNumbers = new ArrayList<>();
        List<Integer> quotaSkippedPageNumbers = new ArrayList<>();
        List<Integer> partialIllegiblePageNumbers = new ArrayList<>();
        List<Integer> redactedPageNumbers = new ArrayList<>();

        for (ExtractedPage p : pages) {
            if (ExtractedPage.SOURCE_BLANK_SKIPPED.equals(p.extractionSource())) {
                String blankMarker = (p.rawText() != null && !p.rawText().isBlank())
                        ? p.rawText()
                        : "[BLANK_PAGE_" + p.pageNumber() + "]";
                sanitized.add(new ExtractedPage(
                        p.pageNumber(),
                        blankMarker,
                        ExtractedPage.SOURCE_BLANK_SKIPPED,
                        false,
                        p.inkDensity(),
                        p.ocrRetries(),
                        p.ocrModelUsed(),
                        p.usedFallbackOcr()
                ));
                continue;
            }

            nonBlankPages++;
            String raw = p.rawText() != null ? p.rawText() : "";
            TextMetrics metrics = computeTextMetrics(raw);

            docTotalAlphanumeric += metrics.alphanumeric();
            docTotalPrintable += metrics.printable();

            double pageRatio = metrics.ratio();
            boolean isQuotaSkipped = ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED.equals(p.extractionSource());
            boolean visionFailedInvariant = (ExtractedPage.SOURCE_VISION_LLM.equals(p.extractionSource())
                    || ExtractedPage.SOURCE_DOCAI_OCR.equals(p.extractionSource()))
                    && (isRepetitionLoop(raw) || isSuspiciouslySparseForInkyPage(raw, p.inkDensity()));

            boolean pageIllegible = isQuotaSkipped
                    || p.illegible()
                    || ExtractedPage.SOURCE_ILLEGIBLE.equals(p.extractionSource())
                    || visionFailedInvariant
                    || metrics.alphanumeric() < MIN_READABLE_CHARS_PER_PAGE
                    || (metrics.printable() > 0 && pageRatio < MIN_ALPHANUMERIC_RATIO);

            if (isQuotaSkipped) {
                quotaSkippedPageNumbers.add(p.pageNumber());
                illegiblePageNumbers.add(p.pageNumber());
                sanitized.add(new ExtractedPage(
                        p.pageNumber(),
                        "[OCR_QUOTA_EXCEEDED_PAGE_" + p.pageNumber() + "]",
                        ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED,
                        true,
                        p.inkDensity(),
                        p.ocrRetries(),
                        p.ocrModelUsed(),
                        p.usedFallbackOcr()
                ));
            } else if (pageIllegible) {
                illegiblePageNumbers.add(p.pageNumber());
                String placeholder = "[ILLEGIBLE_SCAN_PAGE_" + p.pageNumber() + "]";
                sanitized.add(new ExtractedPage(
                        p.pageNumber(),
                        placeholder,
                        ExtractedPage.SOURCE_ILLEGIBLE,
                        true,
                        p.inkDensity(),
                        p.ocrRetries(),
                        p.ocrModelUsed(),
                        p.usedFallbackOcr()
                ));
            } else {
                totalReadableAlphanumeric += metrics.alphanumeric();
                String clean = Normalizer.normalize(sanitizePageText(raw), Normalizer.Form.NFC);
                if (containsPartialIllegibleMarker(clean)) {
                    partialIllegiblePageNumbers.add(p.pageNumber());
                }
                if (containsRedactedMarker(clean)) {
                    redactedPageNumbers.add(p.pageNumber());
                }
                sanitized.add(new ExtractedPage(
                        p.pageNumber(),
                        clean,
                        p.extractionSource(),
                        false,
                        p.inkDensity(),
                        p.ocrRetries(),
                        p.ocrModelUsed(),
                        p.usedFallbackOcr()
                ));
            }
        }

        List<Integer> illegibleSorted = illegiblePageNumbers.stream().distinct().sorted().toList();
        List<Integer> partialSorted = partialIllegiblePageNumbers.stream().distinct().sorted().toList();
        List<Integer> redactedSorted = redactedPageNumbers.stream().distinct().sorted().toList();

        if (totalReadableAlphanumeric < MIN_ALPHANUMERIC_CHARS_PER_DOC) {
            double overallRatio = docTotalPrintable > 0
                    ? (double) docTotalAlphanumeric / docTotalPrintable
                    : 0.0;

            if (docTotalAlphanumeric >= MIN_ALPHANUMERIC_CHARS_PER_DOC && overallRatio < MIN_ALPHANUMERIC_RATIO) {
                return new QualityCheckResult(
                        false,
                        String.format("Document text quality is too low (excessive noise or corrupted scan, ratio %.2f < %.2f)",
                                overallRatio, MIN_ALPHANUMERIC_RATIO),
                        sanitized,
                        IngestionStatus.FAILED_LOW_QUALITY,
                        illegibleSorted,
                        partialSorted,
                        redactedSorted
                );
            }

            return new QualityCheckResult(
                    false,
                    "Document contains insufficient text (< 40 alphanumeric characters)",
                    sanitized,
                    IngestionStatus.FAILED_LOW_QUALITY,
                    illegibleSorted,
                    partialSorted,
                    redactedSorted
            );
        }

        int nonQuotaIllegibleCount = (int) illegibleSorted.stream()
                .filter(pNum -> !quotaSkippedPageNumbers.contains(pNum))
                .count();

        int maxAllowedBadPages = (nonBlankPages < singlePageGraceMinPages)
                ? 0
                : Math.max(1, (int) Math.floor(nonBlankPages * maxIllegiblePageRatio + 1e-9));

        if (nonQuotaIllegibleCount > maxAllowedBadPages) {
            return new QualityCheckResult(
                    false,
                    String.format("Document quality rejected: %d of %d non-blank page(s) are illegible (max allowed: %d)",
                            illegibleSorted.size(), nonBlankPages, maxAllowedBadPages),
                    sanitized,
                    IngestionStatus.FAILED_LOW_QUALITY,
                    illegibleSorted,
                    partialSorted,
                    redactedSorted
            );
        }

        if (!quotaSkippedPageNumbers.isEmpty()) {
            String quotaWarning = "OCR monthly or per-document quota limit reached; partial document preserved ("
                    + quotaSkippedPageNumbers.size() + " scanned page(s) skipped: " + quotaSkippedPageNumbers + ").";
            return new QualityCheckResult(
                    true,
                    quotaWarning,
                    sanitized,
                    IngestionStatus.READY_WITH_WARNINGS,
                    illegibleSorted,
                    partialSorted,
                    redactedSorted
            );
        }

        if (!illegibleSorted.isEmpty() || !partialSorted.isEmpty()) {
            return new QualityCheckResult(
                    true,
                    buildWarningSummary(illegibleSorted, partialSorted, redactedSorted),
                    sanitized,
                    IngestionStatus.READY_WITH_WARNINGS,
                    illegibleSorted,
                    partialSorted,
                    redactedSorted
            );
        }

        return new QualityCheckResult(
                true,
                null,
                sanitized,
                IngestionStatus.READY,
                List.of(),
                List.of(),
                redactedSorted
        );
    }

    private static String buildWarningSummary(
            List<Integer> illegiblePages,
            List<Integer> partialIllegiblePages,
            List<Integer> redactedPages
    ) {
        List<String> parts = new ArrayList<>(3);
        if (!illegiblePages.isEmpty()) {
            parts.add("illegible page(s) " + illegiblePages);
        }
        if (!partialIllegiblePages.isEmpty()) {
            parts.add("partial [ILLEGIBLE] span(s) on page(s) " + partialIllegiblePages);
        }
        if (!redactedPages.isEmpty()) {
            parts.add("[REDACTED] span(s) on page(s) " + redactedPages);
        }
        return "Document processed with warnings: " + String.join("; ", parts) + ".";
    }

    /**
     * Counts letters, digits, and Unicode combining marks ({@code \p{M}}) so Indic vowel signs
     * and virama/halant characters are accurately scored across Kannada, Tamil, Hindi, Marathi, etc.
     */
    public static int countAlphanumeric(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isScriptChar(cp)) {
                count++;
            }
        }
        return count;
    }

    private static boolean isScriptChar(int codePoint) {
        if (Character.isLetterOrDigit(codePoint)) {
            return true;
        }
        int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static TextMetrics computeTextMetrics(String text) {
        if (text == null || text.isEmpty()) {
            return new TextMetrics(0, 0);
        }
        int alphanumeric = 0;
        int printable = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isScriptChar(cp)) {
                alphanumeric++;
                printable++;
            } else if (!Character.isWhitespace(cp) && !Character.isISOControl(cp)) {
                printable++;
            }
        }
        return new TextMetrics(alphanumeric, printable);
    }

    private record TextMetrics(int alphanumeric, int printable) {
        double ratio() {
            return printable > 0 ? (double) alphanumeric / printable : 0.0;
        }
    }

    private String sanitizePageText(String text) {
        if (text == null) return "";
        return text.replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "").trim();
    }
}
