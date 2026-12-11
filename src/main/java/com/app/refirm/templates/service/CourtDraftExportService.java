package com.app.refirm.templates.service;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import org.apache.poi.xwpf.usermodel.*;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Native Indian court-grade exporter rendering canonical {@link DocumentBlock} arrays
 * into Apache POI {@code .docx} (with exact {@code CTPageSz}, {@code CTPageMar}, right-aligned
 * party tab stops, native tables, and highlighted {@code [FILL: ...]} blanks) and
 * OpenHTMLtoPDF {@code .pdf} matching {@link CourtFormatProfile} geometry 1:1.
 */
@Service
public class CourtDraftExportService {

    private static final String FONT_TIMES_NEW_ROMAN = "Times New Roman";
    private static final Pattern FILL_SPAN_PATTERN = Pattern.compile("(\\[FILL:[^\\]]*\\])");
    private static final Pattern STRAY_FILL_ASTERISKS_PATTERN = Pattern.compile("\\*{2,3}(?=\\[FILL:)|(?<=\\])\\*{2,3}");
    private static final Pattern INLINE_MARKDOWN_PATTERN = Pattern.compile("(\\*\\*\\*[^*\\n]+\\*\\*\\*|\\*\\*[^*\\n]+\\*\\*|\\*[^*\\n]+\\*)");
    private static final Pattern UNDERSCORE_BLANK_PATTERN = Pattern.compile("(_{3,})");
    private static final Pattern PIPE_SEPARATOR_PATTERN = Pattern.compile("^\\|[\\s\\-:|]+\\|$");
    private static final Pattern PAGE_BREAK_SECTION_HEADING_PATTERN = Pattern.compile(
            "(?i)^(?:AFFIDAVIT|SUPPORTING\\s+AFFIDAVIT(?:\\s*\\([^)]*\\))?|LIST\\s+OF\\s+ANNEXURES|INDEX\\s+OF\\s+ANNEXURES)$"
    );
    private static final Pattern SECTION_HEADING_LINE_PATTERN = Pattern.compile(
            "(?i)^(?:MOST\\s+RESPECTFULLY\\s+SHOWETH:?|THE\\s+PLAINTIFF\\s+MOST\\s+RESPECTFULLY\\s+SHOWETH:?|AFFIDAVIT|SUPPORTING\\s+AFFIDAVIT(?:\\s*\\([^)]*\\))?|VERIFICATION|LIST\\s+OF\\s+ANNEXURES|INDEX\\s+OF\\s+ANNEXURES|FACTS\\s+AND\\s+APPREHENSION\\s+OF\\s+ARREST|GROUNDS|PRAYER|RELIEFS\\s+SOUGHT)$"
    );
    private static final Pattern ALL_CAPS_HEADER_PREFIX_PATTERN = Pattern.compile(
            "^(?:BEFORE THE HON'BLE|IN THE (?:HIGH |SUPREME )?COURT|APPLICATION (?:UNDER|FOR)|CRIMINAL MISCELLANEOUS|WRIT PETITION|PETITION UNDER|PLAINT UNDER|MEMO(?:RANDUM)? OF|ORIGINAL APPLICATION|CONSUMER COMPLAINT|SPECIAL LEAVE|SUIT NO\\.|CASE NO\\.)"
    );
    private static final Pattern CAUSE_TITLE_AT_CITY_PATTERN = Pattern.compile("^(.*?)\\s+AT\\s+([A-Z][A-Z\\s]{2,})$");
    private static final Pattern PLACE_DATE_BLOCK_PATTERN = Pattern.compile("(?is)^\\s*(?:\\*\\*)?Place:");
    private static final Pattern ANNEXURES_HEADING_PATTERN = Pattern.compile("(?i)^(?:list|index)\\s+of\\s+annexures$");
    private static final Pattern PARTY_ROLE_TAIL_PATTERN = Pattern.compile("^(.*?)(\\s+\\.\\.\\.\\*{0,3}(?:PETITIONER|RESPONDENT|COMPLAINANT|OPPOSITE\\s+PARTY|APPLICANT|ACCUSED|APPELLANT|PLAINTIFF|DEFENDANT).*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern STANDALONE_PARTY_ROLE_PATTERN = Pattern.compile("^\\s*\\.\\.\\.\\*{0,3}(?:PETITIONER|RESPONDENT|COMPLAINANT|OPPOSITE\\s+PARTY|APPLICANT|ACCUSED|APPELLANT|PLAINTIFF|DEFENDANT).*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOWRAP_MONEY_PATTERN = Pattern.compile("(?i)\\b(Rs\\.?)\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)(?:\\s*(/-))?");
    private static final int MAX_KEEP_TOGETHER_GROUP_CHARS = 900;

    private final WorkspaceDraftRepository draftRepository;

    @Autowired
    public CourtDraftExportService(WorkspaceDraftRepository draftRepository) {
        this.draftRepository = draftRepository;
    }

    public record ExportedDocument(byte[] bytes, String safeFilename) {}

    public record CourtFormatSpec(
            CourtFormatProfile profile,
            int pageWidthTwips,
            int pageHeightTwips,
            int leftMarginTwips,
            int rightMarginTwips,
            int topMarginTwips,
            int bottomMarginTwips,
            int fontSizePt,
            double lineSpacing,
            String cssPageSize,
            String cssPageMargin
    ) {
        public static CourtFormatSpec forProfile(CourtFormatProfile profile) {
            CourtFormatProfile effective = profile != null ? profile : CourtFormatProfile.DISTRICT_STANDARD;
            return switch (effective) {
                case SC_A4 -> new CourtFormatSpec(
                        CourtFormatProfile.SC_A4,
                        11906, 16838, // A4 210mm x 297mm
                        2268, 2268, 1134, 1134, // 40mm L/R, 20mm T/B
                        14, 1.5,
                        "210mm 297mm", "20mm 40mm 20mm 40mm"
                );
                case HC_A4 -> new CourtFormatSpec(
                        CourtFormatProfile.HC_A4,
                        11906, 16838, // A4
                        2160, 1440, 1440, 1440, // 1.5in L, 1.0in R/T/B
                        14, 1.5,
                        "A4", "1in 1in 1in 1.5in"
                );
                case HC_LEGAL -> new CourtFormatSpec(
                        CourtFormatProfile.HC_LEGAL,
                        12240, 20160, // Legal 8.5in x 14in
                        2520, 1440, 1440, 1440, // 1.75in L, 1.0in R/T/B
                        14, 1.5,
                        "8.5in 14in", "1in 1in 1in 1.75in"
                );
                case LEGAL_NOTICE -> new CourtFormatSpec(
                        CourtFormatProfile.LEGAL_NOTICE,
                        11906, 16838, // A4
                        1440, 1440, 1440, 1440, // 1.0in all sides
                        12, 1.15,
                        "A4", "1in"
                );
                case DISTRICT_STANDARD -> new CourtFormatSpec(
                        CourtFormatProfile.DISTRICT_STANDARD,
                        11906, 16838, // A4
                        2160, 1440, 1440, 1440, // 1.5in L, 1.0in R/T/B
                        12, 1.5,
                        "A4", "1in 1in 1in 1.5in"
                );
            };
        }
    }

    @Transactional(readOnly = true)
    public ExportedDocument exportToDocx(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            CourtFormatProfile overrideProfile
    ) {
        WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));

        CourtFormatSpec spec = CourtFormatSpec.forProfile(overrideProfile != null ? overrideProfile : draft.getCourtFormatProfile());
        List<DocumentBlock> blocks = resolveEffectiveBlocks(draft);
        byte[] bytes = renderDocxBytes(blocks, spec);
        return new ExportedDocument(bytes, sanitizeDownloadTitle(draft.getTitle()) + ".docx");
    }

    @Transactional(readOnly = true)
    public ExportedDocument exportToPdf(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            CourtFormatProfile overrideProfile
    ) {
        WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));

        CourtFormatSpec spec = CourtFormatSpec.forProfile(overrideProfile != null ? overrideProfile : draft.getCourtFormatProfile());
        List<DocumentBlock> blocks = resolveEffectiveBlocks(draft);
        byte[] bytes = renderPdfBytes(blocks, spec);
        return new ExportedDocument(bytes, sanitizeDownloadTitle(draft.getTitle()) + ".pdf");
    }

    public byte[] renderDocxBytes(List<DocumentBlock> blocks, CourtFormatSpec spec) {
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            applyPageGeometry(doc, spec);
            int usableWidthTwips = Math.max(2000, spec.pageWidthTwips() - spec.leftMarginTwips() - spec.rightMarginTwips());

            int renderedBlocks = 0;
            for (int bIdx = 0; bIdx < blocks.size(); bIdx++) {
                DocumentBlock block = blocks.get(bIdx);
                if (block.type() == BlockType.TABLE) {
                    boolean pageBreakBefore = renderedBlocks > 0 && isPageBreakSectionBlock(block, "");
                    renderDocxTable(doc, block, spec, usableWidthTwips, pageBreakBefore);
                    renderedBlocks++;
                    continue;
                }

                String text = resolveRenderText(block);
                if (text.isBlank() || isHorizontalRuleOnly(text)) {
                    continue;
                }

                if (block.type() == BlockType.PARTY_BLOCK) {
                    renderDocxPartyBlock(doc, text, spec, usableWidthTwips);
                    renderedBlocks++;
                    continue;
                }

                int keepEndIdx = resolveVerificationGroupEndIndex(blocks, bIdx);
                boolean nextIsSignatureOrTable = bIdx + 1 < blocks.size()
                        && (blocks.get(bIdx + 1).type() == BlockType.SIGNATURE || blocks.get(bIdx + 1).type() == BlockType.TABLE);
                boolean keepBlockNext = block.type() == BlockType.HEADING
                        || keepEndIdx > bIdx
                        || ((block.type() == BlockType.AFFIDAVIT || PLACE_DATE_BLOCK_PATTERN.matcher(text.trim()).find()) && nextIsSignatureOrTable);
                boolean pageBreakBefore = renderedBlocks > 0 && isPageBreakSectionBlock(block, text);
                if (keepEndIdx > bIdx) {
                    for (int g = bIdx; g <= keepEndIdx; g++) {
                        DocumentBlock gb = blocks.get(g);
                        String gText = resolveRenderText(gb);
                        if (gText.isBlank() || isHorizontalRuleOnly(gText)) continue;
                        boolean gBreak = (g == bIdx) && renderedBlocks > 0 && isPageBreakSectionBlock(gb, gText);
                        renderDocxTextBlock(doc, gb, gText, spec, g < keepEndIdx, gBreak);
                        renderedBlocks++;
                    }
                    bIdx = keepEndIdx;
                } else {
                    renderDocxTextBlock(doc, block, text, spec, keepBlockNext && nextIsSignatureOrTable || block.type() == BlockType.HEADING, pageBreakBefore);
                    renderedBlocks++;
                }
            }

            doc.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed generating court DOCX export: " + e.getMessage(), e);
        }
    }

    public byte[] renderPdfBytes(List<DocumentBlock> blocks, CourtFormatSpec spec) {
        String xhtml = buildCourtXhtml(blocks, spec);
        org.jsoup.nodes.Document jsoupDoc = Jsoup.parse(xhtml);
        jsoupDoc.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml);
        org.w3c.dom.Document w3cDoc = new W3CDom().fromJsoup(jsoupDoc);

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.withW3cDocument(w3cDoc, null);
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Failed generating court PDF export: " + e.getMessage(), e);
        }
    }

    private void applyPageGeometry(XWPFDocument doc, CourtFormatSpec spec) {
        CTBody body = doc.getDocument().getBody();
        CTSectPr sectPr = body.isSetSectPr() ? body.getSectPr() : body.addNewSectPr();
        CTPageSz pgSz = sectPr.isSetPgSz() ? sectPr.getPgSz() : sectPr.addNewPgSz();
        pgSz.setW(BigInteger.valueOf(spec.pageWidthTwips()));
        pgSz.setH(BigInteger.valueOf(spec.pageHeightTwips()));

        CTPageMar pgMar = sectPr.isSetPgMar() ? sectPr.getPgMar() : sectPr.addNewPgMar();
        pgMar.setLeft(BigInteger.valueOf(spec.leftMarginTwips()));
        pgMar.setRight(BigInteger.valueOf(spec.rightMarginTwips()));
        pgMar.setTop(BigInteger.valueOf(spec.topMarginTwips()));
        pgMar.setBottom(BigInteger.valueOf(spec.bottomMarginTwips()));
    }

    private void renderDocxTable(XWPFDocument doc, DocumentBlock block, CourtFormatSpec spec, int usableWidthTwips, boolean pageBreakBefore) {
        TableData td = extractTableData(block);
        renderDocxTableData(doc, td, spec, usableWidthTwips, pageBreakBefore);
    }

    private void renderDocxTableData(XWPFDocument doc, TableData td, CourtFormatSpec spec, int usableWidthTwips, boolean pageBreakBefore) {
        if (td == null || (td.rows().isEmpty() && td.headers().isEmpty())) {
            return;
        }
        if (pageBreakBefore) {
            doc.createParagraph().setPageBreak(true);
        }
        int totalRows = (td.headers().isEmpty() ? 0 : 1) + td.rows().size();
        int cols = Math.max(1, td.columnCount());
        XWPFTable table = doc.createTable(totalRows, cols);
        table.setCellMargins(80, 110, 80, 110);
        int[] colPercentages = resolveTableColumnPercentages(td);
        if (usableWidthTwips > 0) {
            table.setTableAlignment(TableRowAlign.CENTER);
            CTTblPr tblPr = table.getCTTbl().getTblPr() != null ? table.getCTTbl().getTblPr() : table.getCTTbl().addNewTblPr();
            CTTblLayoutType layout = tblPr.isSetTblLayout() ? tblPr.getTblLayout() : tblPr.addNewTblLayout();
            layout.setType(STTblLayoutType.FIXED);
            CTTblWidth tblW = tblPr.isSetTblW() ? tblPr.getTblW() : tblPr.addNewTblW();
            tblW.setType(STTblWidth.DXA);
            tblW.setW(BigInteger.valueOf(usableWidthTwips));
            CTTblGrid grid = table.getCTTbl().getTblGrid() != null ? table.getCTTbl().getTblGrid() : table.getCTTbl().addNewTblGrid();
            while (grid.sizeOfGridColArray() > 0) {
                grid.removeGridCol(0);
            }
            for (int c = 0; c < cols; c++) {
                int colTwips = Math.max(720, (usableWidthTwips * colPercentages[c]) / 100);
                grid.addNewGridCol().setW(BigInteger.valueOf(colTwips));
            }
        }
        int rIdx = 0;

        if (!td.headers().isEmpty()) {
            XWPFTableRow headerRow = table.getRow(rIdx++);
            for (int c = 0; c < cols; c++) {
                XWPFTableCell cell = headerRow.getCell(c);
                cell.setColor("F3F4F6");
                if (usableWidthTwips > 0 && c < colPercentages.length) {
                    cell.setWidth(String.valueOf(Math.max(720, (usableWidthTwips * colPercentages[c]) / 100)));
                }
                XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
                p.setSpacingAfter(40);
                String cellText = c < td.headers().size() ? td.headers().get(c) : "";
                appendStyledMarkdownRuns(p, stripHeadingPrefix(cellText), Math.max(10, spec.fontSizePt() - 1), true, false);
            }
        }
        for (List<String> row : td.rows()) {
            XWPFTableRow dataRow = table.getRow(rIdx++);
            for (int c = 0; c < cols; c++) {
                XWPFTableCell cell = dataRow.getCell(c);
                if (usableWidthTwips > 0 && c < colPercentages.length) {
                    cell.setWidth(String.valueOf(Math.max(720, (usableWidthTwips * colPercentages[c]) / 100)));
                }
                XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
                p.setSpacingAfter(40);
                String cellText = c < row.size() ? row.get(c) : "";
                appendStyledMarkdownRuns(p, cellText, Math.max(10, spec.fontSizePt() - 1), false, false);
            }
        }
        doc.createParagraph().setSpacingAfter(80);
    }

    private int[] resolveTableColumnPercentages(TableData td) {
        int cols = Math.max(1, td.columnCount());
        if (cols == 3 && !td.headers().isEmpty()) {
            String h0 = td.headers().get(0) != null ? td.headers().get(0).toLowerCase(Locale.ROOT) : "";
            if (h0.contains("annexure") || h0.contains("sl") || h0.contains("s.no") || h0.contains("sr")) {
                return new int[]{24, 62, 14};
            }
        }
        int[] even = new int[cols];
        Arrays.fill(even, Math.max(10, 100 / cols));
        return even;
    }

    private void renderDocxPartyBlock(XWPFDocument doc, String text, CourtFormatSpec spec, int usableWidthTwips) {
        String[] lines = text.replace("\r\n", "\n").split("\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            XWPFParagraph p = doc.createParagraph();
            p.setSpacingBetween(spec.lineSpacing());
            p.setSpacingAfter(40);

            if ("VERSUS".equalsIgnoreCase(stripBoldDelimiters(line))) {
                p.setAlignment(ParagraphAlignment.CENTER);
                appendStyledMarkdownRuns(p, line, spec.fontSizePt(), true, false);
                continue;
            }

            if (STANDALONE_PARTY_ROLE_PATTERN.matcher(line).matches()) {
                addRightTabStop(p, usableWidthTwips);
                XWPFRun tabRun = p.createRun();
                tabRun.addTab();
                appendStyledMarkdownRuns(p, line, spec.fontSizePt(), true, false);
                continue;
            }

            Matcher tailMatcher = PARTY_ROLE_TAIL_PATTERN.matcher(line);
            if (tailMatcher.matches()) {
                addRightTabStop(p, usableWidthTwips);
                appendStyledMarkdownRuns(p, tailMatcher.group(1).trim(), spec.fontSizePt(), false, false);
                XWPFRun tabRun = p.createRun();
                tabRun.addTab();
                appendStyledMarkdownRuns(p, tailMatcher.group(2).trim(), spec.fontSizePt(), true, false);
                continue;
            }

            p.setAlignment(ParagraphAlignment.LEFT);
            appendStyledMarkdownRuns(p, line, spec.fontSizePt(), false, false);
        }
        doc.createParagraph().setSpacingAfter(60);
    }

    private void renderDocxTextBlock(
            XWPFDocument doc,
            DocumentBlock block,
            String text,
            CourtFormatSpec spec,
            boolean keepBlockWithNext,
            boolean pageBreakBefore
    ) {
        int usableWidthTwips = Math.max(2000, spec.pageWidthTwips() - spec.leftMarginTwips() - spec.rightMarginTwips());
        boolean isHeaderCapsBlock = block.role() == BlockRole.HEADER
                || block.type() == BlockType.CAUSE_TITLE
                || block.type() == BlockType.SUBJECT_TITLE;
        boolean isBodySpacingBlock = block.type() == BlockType.PARAGRAPH
                || block.type() == BlockType.AI_SECTION
                || block.type() == BlockType.AFFIDAVIT
                || block.type() == BlockType.VERIFICATION;

        List<BlockSegment> segments = splitTextAndPipeTables(text);
        boolean pageBreakApplied = false;
        for (int sIdx = 0; sIdx < segments.size(); sIdx++) {
            BlockSegment seg = segments.get(sIdx);
            if (seg.isTable()) {
                renderDocxTableData(doc, seg.table(), spec, usableWidthTwips, pageBreakBefore && !pageBreakApplied);
                pageBreakApplied = true;
                continue;
            }
            List<String> lines = seg.lines();
            boolean isLastSegment = (sIdx == segments.size() - 1);
            for (int i = 0; i < lines.size(); i++) {
                String rawLine = lines.get(i);
                boolean headingLine = isSectionHeadingLine(block, rawLine);
                String line = stripHeadingPrefix(rawLine);
                if (isHeaderCapsBlock) {
                    line = normalizeAllCapsHeaderLine(line);
                }
                XWPFParagraph p = doc.createParagraph();
                if (pageBreakBefore && !pageBreakApplied) {
                    p.setPageBreak(true);
                    pageBreakApplied = true;
                }
                p.setSpacingBetween(spec.lineSpacing());
                if (headingLine) {
                    p.setSpacingBefore(160);
                    p.setSpacingAfter(100);
                    p.setKeepNext(true);
                } else if (isBodySpacingBlock) {
                    p.setSpacingAfter(200);
                } else if (block.type() == BlockType.SIGNATURE) {
                    p.setSpacingAfter(i == lines.size() - 1 ? 160 : 80);
                } else {
                    p.setSpacingAfter(i == lines.size() - 1 ? 160 : 60);
                }
                if ((block.type() == BlockType.SIGNATURE || (keepBlockWithNext && isLastSegment))
                        && (i < lines.size() - 1 || (keepBlockWithNext && isLastSegment))) {
                    p.setKeepNext(true);
                }

                switch (block.type()) {
                    case CAUSE_TITLE -> {
                        p.setAlignment(ParagraphAlignment.CENTER);
                        appendStyledMarkdownRuns(p, line, spec.fontSizePt(), true, false);
                    }
                    case SUBJECT_TITLE -> {
                        p.setAlignment(ParagraphAlignment.CENTER);
                        appendStyledMarkdownRuns(p, line, spec.fontSizePt(), true, true);
                    }
                    case HEADING -> {
                        p.setAlignment(mapPoiAlignment(block.align(), ParagraphAlignment.LEFT));
                        p.setKeepNext(true);
                        appendStyledMarkdownRuns(p, line, spec.fontSizePt(), true, false);
                    }
                    case SIGNATURE -> {
                        p.setAlignment(ParagraphAlignment.RIGHT);
                        appendStyledMarkdownRuns(p, line, spec.fontSizePt(), false, false);
                    }
                    default -> {
                        if (headingLine) {
                            boolean centerHeading = isCenteredClosingHeading(line);
                            p.setAlignment(centerHeading ? ParagraphAlignment.CENTER : ParagraphAlignment.LEFT);
                            appendStyledMarkdownRuns(p, line, spec.fontSizePt(), true, false);
                        } else {
                            p.setAlignment(mapPoiAlignment(block.align(), ParagraphAlignment.BOTH));
                            appendStyledMarkdownRuns(p, line, spec.fontSizePt(), false, false);
                        }
                    }
                }
            }
        }
    }

    private void addRightTabStop(XWPFParagraph p, int tabPosTwips) {
        CTPPr pPr = p.getCTP().isSetPPr() ? p.getCTP().getPPr() : p.getCTP().addNewPPr();
        CTTabs tabs = pPr.isSetTabs() ? pPr.getTabs() : pPr.addNewTabs();
        CTTabStop tab = tabs.addNewTab();
        tab.setVal(STTabJc.RIGHT);
        tab.setPos(BigInteger.valueOf(tabPosTwips));
    }

    private void appendStyledMarkdownRuns(
            XWPFParagraph p,
            String text,
            int fontSizePt,
            boolean defaultBold,
            boolean underline
    ) {
        if (text == null || text.isEmpty()) {
            return;
        }
        // Protect contiguous underscore blanks (_{3,}) BEFORE inline Markdown matching
        ProtectedBlanks protectedBlanks = protectUnderscoreBlanks(text);
        String masked = protectedBlanks.maskedText();
        Matcher mdMatcher = INLINE_MARKDOWN_PATTERN.matcher(masked);
        int cursor = 0;
        while (mdMatcher.find()) {
            if (mdMatcher.start() > cursor) {
                appendPlainOrFillRuns(p, restoreUnderscoreBlanks(masked.substring(cursor, mdMatcher.start()), protectedBlanks.tokens()), fontSizePt, defaultBold, false, underline);
            }
            String token = mdMatcher.group(1);
            boolean bold = defaultBold;
            boolean italic = false;
            String inner = token;
            if (token.startsWith("***") && token.endsWith("***") && token.length() > 6) {
                bold = true;
                italic = true;
                inner = token.substring(3, token.length() - 3);
            } else if (token.startsWith("**") && token.endsWith("**") && token.length() > 4) {
                bold = true;
                inner = token.substring(2, token.length() - 2);
            } else if (token.startsWith("*") && token.endsWith("*") && token.length() > 2) {
                italic = true;
                inner = token.substring(1, token.length() - 1);
            }
            appendPlainOrFillRuns(p, restoreUnderscoreBlanks(inner, protectedBlanks.tokens()), fontSizePt, bold, italic, underline);
            cursor = mdMatcher.end();
        }
        if (cursor < masked.length()) {
            appendPlainOrFillRuns(p, restoreUnderscoreBlanks(masked.substring(cursor), protectedBlanks.tokens()), fontSizePt, defaultBold, false, underline);
        }
    }

    private void appendPlainOrFillRuns(
            XWPFParagraph p,
            String span,
            int fontSizePt,
            boolean bold,
            boolean italic,
            boolean underline
    ) {
        if (span == null || span.isEmpty()) {
            return;
        }
        String cleaned = stripStrayFillAsterisks(span);
        Matcher fillMatcher = FILL_SPAN_PATTERN.matcher(cleaned);
        int cursor = 0;
        while (fillMatcher.find()) {
            if (fillMatcher.start() > cursor) {
                XWPFRun plainRun = createStyledRun(p, fontSizePt, bold, italic, underline);
                plainRun.setText(cleaned.substring(cursor, fillMatcher.start()));
            }
            XWPFRun fillRun = createStyledRun(p, fontSizePt, true, italic, underline);
            fillRun.setText(fillMatcher.group(1));
            CTRPr rPr = fillRun.getCTR().isSetRPr() ? fillRun.getCTR().getRPr() : fillRun.getCTR().addNewRPr();
            CTHighlight highlight = rPr.addNewHighlight();
            highlight.setVal(STHighlightColor.YELLOW);
            cursor = fillMatcher.end();
        }
        if (cursor < cleaned.length()) {
            XWPFRun tailRun = createStyledRun(p, fontSizePt, bold, italic, underline);
            tailRun.setText(cleaned.substring(cursor));
        }
    }

    private XWPFRun createStyledRun(XWPFParagraph p, int fontSizePt, boolean bold, boolean italic, boolean underline) {
        XWPFRun run = p.createRun();
        run.setFontFamily(FONT_TIMES_NEW_ROMAN);
        run.setFontSize(fontSizePt);
        run.setBold(bold);
        run.setItalic(italic);
        if (underline) {
            run.setUnderline(UnderlinePatterns.SINGLE);
        }
        return run;
    }

    public String buildCourtXhtml(List<DocumentBlock> blocks, CourtFormatSpec spec) {
        StringBuilder body = new StringBuilder();
        int renderedBlocks = 0;
        for (int bIdx = 0; bIdx < blocks.size(); bIdx++) {
            DocumentBlock block = blocks.get(bIdx);
            if (block.type() == BlockType.TABLE) {
                boolean pageBreakBefore = renderedBlocks > 0 && isPageBreakSectionBlock(block, "");
                body.append(renderHtmlTable(block, pageBreakBefore));
                renderedBlocks++;
                continue;
            }
            String text = resolveRenderText(block);
            if (text.isBlank() || isHorizontalRuleOnly(text)) {
                continue;
            }
            text = sanitizeWinAnsiPdfText(text);

            if (block.type() == BlockType.PARTY_BLOCK) {
                body.append(renderHtmlPartyBlock(text));
                renderedBlocks++;
                continue;
            }

            boolean pageBreakBefore = renderedBlocks > 0 && isPageBreakSectionBlock(block, text);

            // Group Place/Date + SIGNATURE or short VERIFICATION (+ "Verified at..." + SIGNATURE) <= 900 chars
            int verificationGroupEnd = resolveVerificationGroupEndIndex(blocks, bIdx);
            if (verificationGroupEnd > bIdx) {
                body.append(pageBreakBefore ? "<div class=\"keep-together page-break-before\">\n" : "<div class=\"keep-together\">\n");
                for (int g = bIdx; g <= verificationGroupEnd; g++) {
                    DocumentBlock gb = blocks.get(g);
                    String gText = sanitizeWinAnsiPdfText(resolveRenderText(gb));
                    if (!gText.isBlank() && !isHorizontalRuleOnly(gText)) {
                        body.append(renderSingleHtmlBlock(gb, gText, false, false));
                        renderedBlocks++;
                    }
                }
                body.append("</div>\n");
                bIdx = verificationGroupEnd;
                continue;
            }
            if (PLACE_DATE_BLOCK_PATTERN.matcher(text.trim()).find()
                    && bIdx + 1 < blocks.size()
                    && blocks.get(bIdx + 1).type() == BlockType.SIGNATURE) {
                String sigText = sanitizeWinAnsiPdfText(resolveRenderText(blocks.get(bIdx + 1)));
                if (text.length() + sigText.length() <= MAX_KEEP_TOGETHER_GROUP_CHARS) {
                    body.append(pageBreakBefore ? "<div class=\"keep-together page-break-before\">\n" : "<div class=\"keep-together\">\n");
                    body.append(renderSingleHtmlBlock(block, text, false, false));
                    bIdx++;
                    body.append(renderSingleHtmlBlock(blocks.get(bIdx), sigText, false, false));
                    body.append("</div>\n");
                    renderedBlocks += 2;
                    continue;
                }
            }

            if (block.type() == BlockType.HEADING
                    && ANNEXURES_HEADING_PATTERN.matcher(stripHeadingPrefix(text.trim())).matches()
                    && bIdx + 1 < blocks.size()
                    && blocks.get(bIdx + 1).type() == BlockType.TABLE) {
                body.append(pageBreakBefore ? "<div class=\"keep-together page-break-before\">\n" : "<div class=\"keep-together\">\n");
                body.append(renderSingleHtmlBlock(block, text, false, false));
                body.append(renderHtmlTable(blocks.get(++bIdx), false));
                body.append("</div>\n");
                renderedBlocks += 2;
                continue;
            }

            boolean keepTailWithSignature = block.type() == BlockType.AFFIDAVIT
                    && bIdx + 1 < blocks.size()
                    && blocks.get(bIdx + 1).type() == BlockType.SIGNATURE;
            body.append(renderSingleHtmlBlock(block, text, pageBreakBefore, keepTailWithSignature));
            renderedBlocks++;
        }

        return """
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml">
                <head>
                    <meta charset="UTF-8"/>
                    <style>
                        @page {
                            size: %s;
                            margin: %s;
                            @bottom-right {
                                content: "Page " counter(page) " of " counter(pages);
                                font-family: 'Times New Roman', Times, serif;
                                font-size: 9pt;
                                color: #444444;
                            }
                        }
                        body {
                            font-family: 'Times New Roman', Times, serif;
                            font-size: %dpt;
                            line-height: %s;
                            color: #111111;
                            overflow-wrap: break-word;
                            word-wrap: break-word;
                            orphans: 2;
                            widows: 2;
                        }
                        .cause-title { display: block; width: 100%%; text-align: center; font-weight: bold; margin-bottom: 8pt; page-break-inside: avoid; }
                        .subject-title { display: block; width: 100%%; text-align: center; font-weight: bold; text-decoration: underline; margin: 10pt 0; page-break-inside: avoid; }
                        .heading-block { font-weight: bold; margin: 10pt 0 5pt 0; page-break-after: avoid; }
                        .heading-center { text-align: center; }
                        .page-break-before { page-break-before: always; }
                        .signature-block { display: block; text-align: right; margin-top: 8pt; page-break-inside: avoid; white-space: normal; overflow-wrap: break-word; word-wrap: break-word; }
                        .keep-together { page-break-inside: avoid; }
                        .keep-next { page-break-after: avoid; }
                        p.para-justify { text-align: justify; margin: 0 0 8pt 0; overflow-wrap: break-word; word-wrap: break-word; orphans: 2; widows: 2; }
                        p.para-left, div.para-left { text-align: left; margin: 0 0 8pt 0; overflow-wrap: break-word; word-wrap: break-word; orphans: 2; widows: 2; }
                        p.para-center { text-align: center; margin: 0 0 8pt 0; }
                        p.para-right { text-align: right; margin: 0 0 8pt 0; }
                        .party-table { display: table; width: 100%%; border-collapse: collapse; margin: 4pt 0 8pt 0; }
                        .party-row { display: table-row; }
                        .party-left { display: table-cell; text-align: left; vertical-align: top; }
                        .party-right { display: table-cell; text-align: right; font-weight: bold; vertical-align: bottom; white-space: nowrap; }
                        .party-versus { text-align: center; font-weight: bold; margin: 4pt 0; }
                        .court-table { width: 100%%; table-layout: fixed; border-collapse: collapse; margin: 6pt 0 10pt 0; }
                        .court-table thead { display: table-header-group; }
                        .court-table tr { page-break-inside: avoid; }
                        .court-table th, .court-table td { border: 1px solid #333333; padding: 5pt 6pt; text-align: left; font-size: %dpt; vertical-align: top; word-wrap: break-word; overflow-wrap: break-word; }
                        .court-table th { font-weight: bold; background-color: #f3f4f6; }
                        .fill-pill { background-color: #fef3c7; font-weight: bold; white-space: normal; word-wrap: break-word; overflow-wrap: break-word; display: inline; }
                        .nowrap-money { white-space: nowrap; }
                    </style>
                </head>
                <body>
                %s
                </body>
                </html>
                """.formatted(
                spec.cssPageSize(),
                spec.cssPageMargin(),
                spec.fontSizePt(),
                spec.lineSpacing(),
                Math.max(10, spec.fontSizePt() - 1),
                body.toString()
        );
    }

    private String renderSingleHtmlBlock(DocumentBlock block, String text, boolean pageBreakBefore, boolean keepTailWithSignature) {
        String cssClass = switch (block.type()) {
            case CAUSE_TITLE -> "cause-title";
            case SUBJECT_TITLE -> "subject-title";
            case HEADING -> isCenteredClosingHeading(stripHeadingPrefix(text.trim())) ? "heading-block heading-center" : "heading-block";
            case SIGNATURE -> "signature-block";
            default -> switch (block.align() != null ? block.align() : BlockAlign.JUSTIFY) {
                case CENTER -> "para-center";
                case RIGHT -> "para-right";
                case LEFT -> "para-left";
                case JUSTIFY -> "para-justify";
            };
        };

        boolean isHeaderCapsBlock = block.role() == BlockRole.HEADER
                || block.type() == BlockType.CAUSE_TITLE
                || block.type() == BlockType.SUBJECT_TITLE;
        boolean separateParagraphLines = block.type() == BlockType.PARAGRAPH
                || block.type() == BlockType.AI_SECTION
                || block.type() == BlockType.AFFIDAVIT
                || block.type() == BlockType.VERIFICATION;

        List<BlockSegment> segments = splitTextAndPipeTables(text);
        if (segments.isEmpty()) {
            return "";
        }

        StringBuilder out = new StringBuilder();
        boolean pageBreakApplied = false;
        for (int sIdx = 0; sIdx < segments.size(); sIdx++) {
            BlockSegment seg = segments.get(sIdx);
            if (seg.isTable()) {
                out.append(renderHtmlTableData(seg.table(), pageBreakBefore && !pageBreakApplied));
                pageBreakApplied = true;
                continue;
            }
            List<String> rawLines = seg.lines();
            List<String> lines = new ArrayList<>(rawLines);
            if (lines.isEmpty()) continue;

            boolean isLastSegment = (sIdx == segments.size() - 1);
            if (separateParagraphLines && !PLACE_DATE_BLOCK_PATTERN.matcher(lines.get(0)).find()) {
                for (int lIdx = 0; lIdx < lines.size(); lIdx++) {
                    String rawLine = lines.get(lIdx);
                    boolean headingLine = isSectionHeadingLine(block, rawLine);
                    String clean = stripHeadingPrefix(rawLine);
                    if (isHeaderCapsBlock) clean = normalizeAllCapsHeaderLine(clean);
                    String breakAttr = (pageBreakBefore && !pageBreakApplied) ? " page-break-before" : "";
                    pageBreakApplied = true;
                    if (headingLine) {
                        String centerAttr = isCenteredClosingHeading(clean) ? " heading-center" : "";
                        out.append("<div class=\"heading-block").append(centerAttr).append(breakAttr).append("\">")
                                .append(formatInlineMarkdownHtml(clean))
                                .append("</div>\n");
                    } else {
                        String keepAttr = (keepTailWithSignature && isLastSegment && lIdx == lines.size() - 1) ? " keep-next" : "";
                        out.append("<p class=\"").append(cssClass).append(breakAttr).append(keepAttr).append("\">")
                                .append(formatInlineMarkdownHtml(clean))
                                .append("</p>\n");
                    }
                }
            } else {
                String breakAttr = (pageBreakBefore && !pageBreakApplied) ? " page-break-before" : "";
                pageBreakApplied = true;
                out.append("<div class=\"").append(cssClass).append(breakAttr).append("\">");
                for (int i = 0; i < lines.size(); i++) {
                    if (i > 0) out.append("<br/>");
                    String clean = stripHeadingPrefix(lines.get(i));
                    if (isHeaderCapsBlock) clean = normalizeAllCapsHeaderLine(clean);
                    out.append(formatInlineMarkdownHtml(clean));
                }
                out.append("</div>\n");
            }
        }
        return out.toString();
    }

    private String renderHtmlPartyBlock(String text) {
        StringBuilder sb = new StringBuilder();
        String[] lines = text.replace("\r\n", "\n").split("\n");
        sb.append("<div class=\"party-block\">\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if ("VERSUS".equalsIgnoreCase(stripBoldDelimiters(line))) {
                sb.append("<div class=\"party-versus\">").append(formatInlineMarkdownHtml(line)).append("</div>\n");
                continue;
            }
            if (STANDALONE_PARTY_ROLE_PATTERN.matcher(line).matches()) {
                sb.append("<div class=\"party-table\"><div class=\"party-row\"><div class=\"party-left\"></div><div class=\"party-right\">")
                        .append(formatInlineMarkdownHtml(line)).append("</div></div></div>\n");
                continue;
            }
            Matcher tail = PARTY_ROLE_TAIL_PATTERN.matcher(line);
            if (tail.matches()) {
                sb.append("<div class=\"party-table\"><div class=\"party-row\"><div class=\"party-left\">")
                        .append(formatInlineMarkdownHtml(tail.group(1).trim()))
                        .append("</div><div class=\"party-right\">")
                        .append(formatInlineMarkdownHtml(tail.group(2).trim()))
                        .append("</div></div></div>\n");
                continue;
            }
            sb.append("<div class=\"para-left\">").append(formatInlineMarkdownHtml(line)).append("</div>\n");
        }
        sb.append("</div>\n");
        return sb.toString();
    }

    private String renderHtmlTable(DocumentBlock block, boolean pageBreakBefore) {
        TableData td = extractTableData(block);
        return renderHtmlTableData(td, pageBreakBefore);
    }

    private String renderHtmlTableData(TableData td, boolean pageBreakBefore) {
        if (td == null || (td.headers().isEmpty() && td.rows().isEmpty())) {
            return "";
        }
        int[] colPercentages = resolveTableColumnPercentages(td);
        String tableClass = pageBreakBefore ? "court-table page-break-before" : "court-table";
        StringBuilder sb = new StringBuilder("<table class=\"").append(tableClass).append("\">\n<colgroup>");
        for (int pct : colPercentages) {
            sb.append("<col style=\"width: ").append(pct).append("%;\"/>");
        }
        sb.append("</colgroup>\n");
        if (!td.headers().isEmpty()) {
            sb.append("<thead><tr>");
            for (String h : td.headers()) {
                String clean = h != null ? sanitizeWinAnsiPdfText(h) : "";
                sb.append("<th>").append(formatInlineMarkdownHtml(clean)).append("</th>");
            }
            sb.append("</tr></thead>\n");
        }
        if (!td.rows().isEmpty()) {
            sb.append("<tbody>\n");
            for (List<String> row : td.rows()) {
                sb.append("<tr>");
                for (int c = 0; c < td.columnCount(); c++) {
                    String val = c < row.size() && row.get(c) != null ? sanitizeWinAnsiPdfText(row.get(c)) : "";
                    sb.append("<td>").append(formatInlineMarkdownHtml(val)).append("</td>");
                }
                sb.append("</tr>\n");
            }
            sb.append("</tbody>\n");
        }
        sb.append("</table>\n");
        return sb.toString();
    }

    private String formatInlineMarkdownHtml(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        ProtectedBlanks protectedBlanks = protectUnderscoreBlanks(text);
        String masked = protectedBlanks.maskedText();
        Matcher md = INLINE_MARKDOWN_PATTERN.matcher(masked);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (md.find()) {
            if (md.start() > cursor) {
                out.append(renderHtmlWithFillAndTokens(restoreUnderscoreBlanks(masked.substring(cursor, md.start()), protectedBlanks.tokens())));
            }
            String token = md.group(1);
            if (token.startsWith("***") && token.endsWith("***") && token.length() > 6) {
                out.append("<strong><em>").append(renderHtmlWithFillAndTokens(restoreUnderscoreBlanks(token.substring(3, token.length() - 3), protectedBlanks.tokens()))).append("</em></strong>");
            } else if (token.startsWith("**") && token.endsWith("**") && token.length() > 4) {
                out.append("<strong>").append(renderHtmlWithFillAndTokens(restoreUnderscoreBlanks(token.substring(2, token.length() - 2), protectedBlanks.tokens()))).append("</strong>");
            } else if (token.startsWith("*") && token.endsWith("*") && token.length() > 2) {
                out.append("<em>").append(renderHtmlWithFillAndTokens(restoreUnderscoreBlanks(token.substring(1, token.length() - 1), protectedBlanks.tokens()))).append("</em>");
            } else {
                out.append(renderHtmlWithFillAndTokens(restoreUnderscoreBlanks(token, protectedBlanks.tokens())));
            }
            cursor = md.end();
        }
        if (cursor < masked.length()) {
            out.append(renderHtmlWithFillAndTokens(restoreUnderscoreBlanks(masked.substring(cursor), protectedBlanks.tokens())));
        }
        return out.toString();
    }

    private String renderHtmlWithFillAndTokens(String span) {
        if (span == null || span.isEmpty()) {
            return "";
        }
        String cleaned = stripStrayFillAsterisks(span);
        Matcher fillMatcher = FILL_SPAN_PATTERN.matcher(cleaned);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (fillMatcher.find()) {
            if (fillMatcher.start() > cursor) {
                out.append(escapeAndProtectMoneyHtml(cleaned.substring(cursor, fillMatcher.start())));
            }
            out.append("<span class=\"fill-pill\">").append(escapeXml(fillMatcher.group(1))).append("</span>");
            cursor = fillMatcher.end();
        }
        if (cursor < cleaned.length()) {
            out.append(escapeAndProtectMoneyHtml(cleaned.substring(cursor)));
        }
        return out.toString();
    }

    private String escapeAndProtectMoneyHtml(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        Matcher moneyMatcher = NOWRAP_MONEY_PATTERN.matcher(raw);
        if (!moneyMatcher.find()) {
            return escapeXml(raw);
        }
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        do {
            if (moneyMatcher.start() > cursor) {
                out.append(escapeXml(raw.substring(cursor, moneyMatcher.start())));
            }
            String prefix = moneyMatcher.group(1);
            String number = moneyMatcher.group(2);
            String slashDash = moneyMatcher.group(3) != null ? "/-" : "";
            out.append("<span class=\"nowrap-money\" style=\"white-space: nowrap;\">")
                    .append(escapeXml(prefix)).append(" ").append(escapeXml(number)).append(escapeXml(slashDash))
                    .append("</span>");
            cursor = moneyMatcher.end();
        } while (moneyMatcher.find());
        if (cursor < raw.length()) {
            out.append(escapeXml(raw.substring(cursor)));
        }
        return out.toString();
    }

    static String sanitizeWinAnsiPdfText(String text) {
        return sanitizeForPdfWinAnsi(text);
    }

    public static String sanitizeForPdfWinAnsi(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String out = text
                .replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201B', '\'')
                .replace('\u2032', '\'')
                .replace('\u201C', '"')
                .replace('\u201D', '"')
                .replace('\u201E', '"')
                .replace('\u2033', '"')
                .replace("\u2026", "...")
                .replace('\u2022', '-')
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace("\uFEFF", "")
                .replace("\u2060", "")
                .replace("\u20B9", "Rs. ")
                .replaceAll("\\s*[\\u2014\\u2013\\u2212]\\s*", " - ")
                .replace('\u2014', '-')
                .replace('\u2013', '-')
                .replace('\u2212', '-')
                .replace('\u2010', '-')
                .replace('\u2011', '-')
                .replaceAll("(?<=\\d)\\s+/-", "/-")
                .replaceAll("(?i)\\b(Rs\\.?)\\s{2,}(?=\\d)", "$1 ");
        return out;
    }

    private String stripStrayFillAsterisks(String text) {
        return text == null ? "" : STRAY_FILL_ASTERISKS_PATTERN.matcher(text).replaceAll("");
    }

    private String normalizeAllCapsHeaderLine(String line) {
        if (line == null || line.isBlank()) {
            return line;
        }
        String withoutFill = FILL_SPAN_PATTERN.matcher(line).replaceAll("");
        String plainLetters = withoutFill.replaceAll("[^A-Za-z]", "");
        int upperCount = 0;
        for (int i = 0; i < plainLetters.length(); i++) {
            if (Character.isUpperCase(plainLetters.charAt(i))) {
                upperCount++;
            }
        }
        String noMdPrefix = stripBoldDelimiters(withoutFill).trim();
        boolean isUpperHeader = !plainLetters.isEmpty()
                && (ALL_CAPS_HEADER_PREFIX_PATTERN.matcher(noMdPrefix).find()
                || (plainLetters.length() >= 8 && (upperCount * 1.0 / plainLetters.length()) >= 0.65));
        if (!isUpperHeader) {
            return line;
        }
        Matcher m = FILL_SPAN_PATTERN.matcher(line);
        StringBuilder sb = new StringBuilder(line.length());
        int cursor = 0;
        while (m.find()) {
            if (m.start() > cursor) {
                sb.append(line.substring(cursor, m.start()).toUpperCase(Locale.ROOT));
            }
            sb.append(m.group(1));
            cursor = m.end();
        }
        if (cursor < line.length()) {
            sb.append(line.substring(cursor).toUpperCase(Locale.ROOT));
        }
        return deduplicateTrailingCityClause(sb.toString());
    }

    private String deduplicateTrailingCityClause(String headerLine) {
        if (headerLine == null || headerLine.isBlank()) {
            return headerLine;
        }
        Matcher m = CAUSE_TITLE_AT_CITY_PATTERN.matcher(headerLine.trim());
        if (!m.matches()) {
            return headerLine;
        }
        String courtPart = m.group(1).trim();
        String cityPart = m.group(2).trim();
        String upperCourt = courtPart.toUpperCase(Locale.ROOT);
        String upperCity = cityPart.toUpperCase(Locale.ROOT);
        if (upperCourt.endsWith(upperCity)
                || upperCourt.contains(", " + upperCity)
                || upperCourt.contains(" AT " + upperCity)
                || upperCourt.contains(" OF " + upperCity)) {
            return courtPart;
        }
        return headerLine;
    }

    private TableData extractTableData(DocumentBlock block) {
        String resolved = block.resolvedContent() != null && !block.resolvedContent().isBlank()
                ? block.resolvedContent()
                : (block.rawContent() != null ? block.rawContent() : "");
        if (!resolved.isBlank() && resolved.contains("|")) {
            List<String> headers = new ArrayList<>();
            List<List<String>> rows = new ArrayList<>();
            String[] lines = resolved.replace("\r\n", "\n").split("\n");
            for (String rawLine : lines) {
                String line = rawLine.trim();
                if (!line.startsWith("|")) continue;
                if (line.matches("^\\|[\\s\\-:|]+\\|$")) continue;
                List<String> cells = parsePipeCells(line);
                if (headers.isEmpty()) {
                    headers.addAll(cells);
                } else {
                    rows.add(cells);
                }
            }
            if (!headers.isEmpty() || !rows.isEmpty()) {
                return new TableData(headers, rows);
            }
        }
        if (block.meta() != null) {
            List<String> headers = toStringList(block.meta().get("headers"));
            List<List<String>> rows = new ArrayList<>();
            if (block.meta().get("rows") instanceof List<?> rawRows) {
                for (Object r : rawRows) {
                    rows.add(toStringList(r));
                }
            }
            return new TableData(headers, rows);
        }
        return new TableData(List.of(), List.of());
    }

    private List<String> parsePipeCells(String pipeLine) {
        String trimmed = pipeLine;
        if (trimmed.startsWith("|")) trimmed = trimmed.substring(1);
        if (trimmed.endsWith("|")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        String[] parts = trimmed.split("(?<!\\\\)\\|", -1);
        List<String> cells = new ArrayList<>(parts.length);
        for (String part : parts) {
            cells.add(part.replace("\\|", "|").trim());
        }
        return cells;
    }

    private List<String> toStringList(Object obj) {
        if (!(obj instanceof List<?> list)) return List.of();
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            out.add(item != null ? item.toString() : "");
        }
        return out;
    }

    private List<DocumentBlock> resolveEffectiveBlocks(WorkspaceDraft draft) {
        if (draft.getDocumentBlocks() != null && !draft.getDocumentBlocks().isEmpty()) {
            return draft.getDocumentBlocks();
        }
        String md = draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "";
        if (md.isBlank()) {
            return List.of();
        }
        String[] chunks = md.replace("\r\n", "\n").split("\\n\\s*\\n");
        List<DocumentBlock> fallback = new ArrayList<>(chunks.length);
        for (int i = 0; i < chunks.length; i++) {
            String chunk = chunks[i].trim();
            if (chunk.isEmpty()) continue;
            BlockType bt = chunk.startsWith("#") ? BlockType.HEADING : BlockType.PARAGRAPH;
            fallback.add(new DocumentBlock(
                    String.format("blk_%02d", i), bt, BlockRole.BOILERPLATE, null, null,
                    bt == BlockType.HEADING ? BlockAlign.LEFT : BlockAlign.JUSTIFY,
                    false, BlockStatus.STATIC, chunk, chunk, List.of(), List.of(), Map.of()
            ));
        }
        return fallback;
    }

    private ParagraphAlignment mapPoiAlignment(BlockAlign align, ParagraphAlignment fallback) {
        if (align == null) return fallback;
        return switch (align) {
            case CENTER -> ParagraphAlignment.CENTER;
            case RIGHT -> ParagraphAlignment.RIGHT;
            case LEFT -> ParagraphAlignment.LEFT;
            case JUSTIFY -> ParagraphAlignment.BOTH;
        };
    }

    private int resolveVerificationGroupEndIndex(List<DocumentBlock> blocks, int startIdx) {
        if (startIdx < 0 || startIdx >= blocks.size() || blocks.get(startIdx).type() != BlockType.VERIFICATION) {
            return startIdx;
        }
        int totalChars = resolveRenderText(blocks.get(startIdx)).length();
        int endIdx = startIdx;
        for (int j = startIdx + 1; j < blocks.size(); j++) {
            DocumentBlock next = blocks.get(j);
            String nText = resolveRenderText(next);
            if (next.type() == BlockType.VERIFICATION) {
                if (totalChars + nText.length() > MAX_KEEP_TOGETHER_GROUP_CHARS) {
                    break;
                }
                totalChars += nText.length();
                endIdx = j;
                continue;
            }
            if (next.type() == BlockType.SIGNATURE) {
                if (totalChars + nText.length() <= MAX_KEEP_TOGETHER_GROUP_CHARS) {
                    endIdx = j;
                }
                break;
            }
            if (nText.isBlank() || isHorizontalRuleOnly(nText)) {
                continue;
            }
            break;
        }
        return endIdx;
    }

    private String resolveRenderText(DocumentBlock block) {
        String raw = (block.resolvedContent() != null && !block.resolvedContent().isBlank())
                ? block.resolvedContent()
                : (block.rawContent() != null ? block.rawContent() : "");
        return HybridTemplateDraftService.stripInlineLatexMath(raw);
    }

    private boolean isHorizontalRuleOnly(String line) {
        return line.replaceAll("\\s+", "").matches("^-{3,}$|^\\*{3,}$");
    }

    private boolean isPageBreakSectionBlock(DocumentBlock block, String text) {
        if (block == null) return false;
        String candidate = block.title() != null && !block.title().isBlank() ? block.title().trim() : "";
        String plainTitle = stripHeadingPrefix(stripBoldDelimiters(candidate));
        if (PAGE_BREAK_SECTION_HEADING_PATTERN.matcher(plainTitle).matches() && block.type() != BlockType.SIGNATURE) {
            return true;
        }
        if (text != null && !text.isBlank()) {
            for (String raw : text.replace("\r\n", "\n").split("\n")) {
                String t = raw.trim();
                if (!t.isEmpty() && !isHorizontalRuleOnly(t)) {
                    String plain = stripHeadingPrefix(stripBoldDelimiters(t));
                    return PAGE_BREAK_SECTION_HEADING_PATTERN.matcher(plain).matches();
                }
            }
        }
        return false;
    }

    private boolean isSectionHeadingLine(DocumentBlock block, String rawLine) {
        if (rawLine == null || rawLine.isBlank()) return false;
        if (block != null && block.type() == BlockType.HEADING) return true;
        String trimmed = rawLine.trim();
        if (trimmed.matches("^#{1,6}\\s+.*")) {
            return true;
        }
        String plain = stripHeadingPrefix(stripBoldDelimiters(trimmed));
        return SECTION_HEADING_LINE_PATTERN.matcher(plain).matches();
    }

    private boolean isCenteredClosingHeading(String headingPlain) {
        if (headingPlain == null) return false;
        String lower = headingPlain.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("affidavit")
                || lower.startsWith("supporting affidavit")
                || lower.startsWith("verification")
                || lower.startsWith("list of annexures")
                || lower.startsWith("index of annexures")
                || lower.startsWith("most respectfully showeth")
                || lower.startsWith("the plaintiff most respectfully showeth");
    }

    private ProtectedBlanks protectUnderscoreBlanks(String text) {
        Matcher m = UNDERSCORE_BLANK_PATTERN.matcher(text);
        if (!m.find()) {
            return new ProtectedBlanks(text, List.of());
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder sb = new StringBuilder(text.length());
        int cursor = 0;
        do {
            sb.append(text, cursor, m.start());
            String placeholder = "@@REFIRM_BLK_" + tokens.size() + "@@";
            tokens.add(m.group(1));
            sb.append(placeholder);
            cursor = m.end();
        } while (m.find());
        sb.append(text, cursor, text.length());
        return new ProtectedBlanks(sb.toString(), tokens);
    }

    private String restoreUnderscoreBlanks(String text, List<String> tokens) {
        if (text == null || tokens == null || tokens.isEmpty() || !text.contains("@@REFIRM_BLK_")) {
            return text;
        }
        String out = text;
        for (int i = 0; i < tokens.size(); i++) {
            out = out.replace("@@REFIRM_BLK_" + i + "@@", tokens.get(i));
        }
        return out;
    }

    private List<BlockSegment> splitTextAndPipeTables(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String[] rawLines = text.replace("\r\n", "\n").split("\n");
        List<BlockSegment> segments = new ArrayList<>();
        List<String> textBuf = new ArrayList<>();
        int idx = 0;
        while (idx < rawLines.length) {
            String trimmed = rawLines[idx].trim();
            if (trimmed.isEmpty() || isHorizontalRuleOnly(trimmed)) {
                idx++;
                continue;
            }
            if (isPipeTableRow(trimmed)) {
                int end = idx;
                while (end < rawLines.length && isPipeTableRow(rawLines[end].trim())) {
                    end++;
                }
                if (end - idx >= 2) {
                    if (!textBuf.isEmpty()) {
                        segments.add(BlockSegment.ofLines(List.copyOf(textBuf)));
                        textBuf.clear();
                    }
                    TableData table = parsePipeTableLines(Arrays.asList(rawLines).subList(idx, end));
                    if (!table.headers().isEmpty() || !table.rows().isEmpty()) {
                        segments.add(BlockSegment.ofTable(table));
                    }
                    idx = end;
                    continue;
                }
            }
            textBuf.add(trimmed);
            idx++;
        }
        if (!textBuf.isEmpty()) {
            segments.add(BlockSegment.ofLines(List.copyOf(textBuf)));
        }
        return segments;
    }

    private boolean isPipeTableRow(String trimmedLine) {
        return trimmedLine != null && trimmedLine.startsWith("|") && trimmedLine.indexOf('|', 1) > 0;
    }

    private TableData parsePipeTableLines(List<String> pipeLines) {
        List<String> headers = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        for (String raw : pipeLines) {
            String line = raw.trim();
            if (PIPE_SEPARATOR_PATTERN.matcher(line).matches()) {
                continue;
            }
            List<String> cells = parsePipeCells(line);
            if (headers.isEmpty()) {
                headers.addAll(cells);
            } else {
                rows.add(cells);
            }
        }
        return new TableData(headers, rows);
    }

    private record ProtectedBlanks(String maskedText, List<String> tokens) {}

    private record BlockSegment(List<String> lines, TableData table) {
        boolean isTable() { return table != null; }
        static BlockSegment ofLines(List<String> lines) { return new BlockSegment(lines, null); }
        static BlockSegment ofTable(TableData table) { return new BlockSegment(List.of(), table); }
    }

    private String stripHeadingPrefix(String line) {
        return line.replaceFirst("^#{1,6}\\s+", "").trim();
    }

    private String stripBoldDelimiters(String line) {
        return line.replace("**", "").trim();
    }

    private String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private String sanitizeDownloadTitle(String title) {
        String raw = (title != null && !title.isBlank()) ? title.trim() : "Refirm_Draft";
        String cleaned = raw.replaceAll("[^a-zA-Z0-9._-]+", "_").replaceAll("^_+|_+$", "");
        return cleaned.isBlank() ? "Refirm_Draft" : cleaned;
    }

    private record TableData(List<String> headers, List<List<String>> rows) {
        int columnCount() {
            int max = headers.size();
            for (List<String> r : rows) {
                max = Math.max(max, r.size());
            }
            return max;
        }
    }
}
