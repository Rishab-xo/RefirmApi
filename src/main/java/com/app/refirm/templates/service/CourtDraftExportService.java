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
    private static final Pattern INLINE_MARKDOWN_PATTERN = Pattern.compile("(\\*\\*\\*[^*]+\\*\\*\\*|\\*\\*[^*]+\\*\\*|\\*[^*\n]+\\*)");
    private static final Pattern PARTY_ROLE_TAIL_PATTERN = Pattern.compile("^(.*?)(\\s+\\.\\.\\.(?:PETITIONER|RESPONDENT|COMPLAINANT|OPPOSITE PARTY|APPLICANT|ACCUSED|APPELLANT|PLAINTIFF|DEFENDANT).*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern STANDALONE_PARTY_ROLE_PATTERN = Pattern.compile("^\\s*\\.\\.\\.(?:PETITIONER|RESPONDENT|COMPLAINANT|OPPOSITE PARTY|APPLICANT|ACCUSED|APPELLANT|PLAINTIFF|DEFENDANT).*$", Pattern.CASE_INSENSITIVE);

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

            for (DocumentBlock block : blocks) {
                if (block.type() == BlockType.TABLE) {
                    renderDocxTable(doc, block, spec);
                    continue;
                }

                String text = resolveRenderText(block);
                if (text.isBlank() || isHorizontalRuleOnly(text)) {
                    continue;
                }

                if (block.type() == BlockType.PARTY_BLOCK) {
                    renderDocxPartyBlock(doc, text, spec, usableWidthTwips);
                    continue;
                }

                renderDocxTextBlock(doc, block, text, spec);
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

    private void renderDocxTable(XWPFDocument doc, DocumentBlock block, CourtFormatSpec spec) {
        TableData td = extractTableData(block);
        if (td.rows().isEmpty() && td.headers().isEmpty()) {
            return;
        }
        int totalRows = (td.headers().isEmpty() ? 0 : 1) + td.rows().size();
        int cols = td.columnCount();
        XWPFTable table = doc.createTable(totalRows, Math.max(1, cols));
        int rIdx = 0;

        if (!td.headers().isEmpty()) {
            XWPFTableRow headerRow = table.getRow(rIdx++);
            for (int c = 0; c < cols; c++) {
                XWPFTableCell cell = headerRow.getCell(c);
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
                XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
                p.setSpacingAfter(40);
                String cellText = c < row.size() ? row.get(c) : "";
                appendStyledMarkdownRuns(p, cellText, Math.max(10, spec.fontSizePt() - 1), false, false);
            }
        }
        doc.createParagraph().setSpacingAfter(80);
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

    private void renderDocxTextBlock(XWPFDocument doc, DocumentBlock block, String text, CourtFormatSpec spec) {
        String[] lines = text.replace("\r\n", "\n").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || isHorizontalRuleOnly(line)) {
                continue;
            }
            XWPFParagraph p = doc.createParagraph();
            p.setSpacingBetween(spec.lineSpacing());
            p.setSpacingAfter(i == lines.length - 1 ? 120 : 40);

            switch (block.type()) {
                case CAUSE_TITLE -> {
                    p.setAlignment(ParagraphAlignment.CENTER);
                    appendStyledMarkdownRuns(p, stripHeadingPrefix(line), spec.fontSizePt(), true, false);
                }
                case SUBJECT_TITLE -> {
                    p.setAlignment(ParagraphAlignment.CENTER);
                    appendStyledMarkdownRuns(p, stripHeadingPrefix(line), spec.fontSizePt(), true, true);
                }
                case HEADING -> {
                    p.setAlignment(mapPoiAlignment(block.align(), ParagraphAlignment.LEFT));
                    appendStyledMarkdownRuns(p, stripHeadingPrefix(line), spec.fontSizePt(), true, false);
                }
                case SIGNATURE -> {
                    p.setAlignment(ParagraphAlignment.RIGHT);
                    appendStyledMarkdownRuns(p, stripHeadingPrefix(line), spec.fontSizePt(), false, false);
                }
                default -> {
                    p.setAlignment(mapPoiAlignment(block.align(), ParagraphAlignment.BOTH));
                    appendStyledMarkdownRuns(p, stripHeadingPrefix(line), spec.fontSizePt(), false, false);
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
        Matcher fillMatcher = FILL_SPAN_PATTERN.matcher(text);
        int cursor = 0;
        while (fillMatcher.find()) {
            if (fillMatcher.start() > cursor) {
                appendMarkdownSpanRuns(p, text.substring(cursor, fillMatcher.start()), fontSizePt, defaultBold, underline);
            }
            String fillText = fillMatcher.group(1);
            XWPFRun fillRun = createStyledRun(p, fontSizePt, true, false, underline);
            fillRun.setText(fillText);
            CTRPr rPr = fillRun.getCTR().isSetRPr() ? fillRun.getCTR().getRPr() : fillRun.getCTR().addNewRPr();
            CTHighlight highlight = rPr.addNewHighlight();
            highlight.setVal(STHighlightColor.YELLOW);
            cursor = fillMatcher.end();
        }
        if (cursor < text.length()) {
            appendMarkdownSpanRuns(p, text.substring(cursor), fontSizePt, defaultBold, underline);
        }
    }

    private void appendMarkdownSpanRuns(
            XWPFParagraph p,
            String span,
            int fontSizePt,
            boolean defaultBold,
            boolean underline
    ) {
        Matcher mdMatcher = INLINE_MARKDOWN_PATTERN.matcher(span);
        int cursor = 0;
        while (mdMatcher.find()) {
            if (mdMatcher.start() > cursor) {
                XWPFRun plainRun = createStyledRun(p, fontSizePt, defaultBold, false, underline);
                plainRun.setText(span.substring(cursor, mdMatcher.start()));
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
            XWPFRun styledRun = createStyledRun(p, fontSizePt, bold, italic, underline);
            styledRun.setText(inner);
            cursor = mdMatcher.end();
        }
        if (cursor < span.length()) {
            XWPFRun tailRun = createStyledRun(p, fontSizePt, defaultBold, false, underline);
            tailRun.setText(span.substring(cursor));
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

    private String buildCourtXhtml(List<DocumentBlock> blocks, CourtFormatSpec spec) {
        StringBuilder body = new StringBuilder();
        for (DocumentBlock block : blocks) {
            if (block.type() == BlockType.TABLE) {
                body.append(renderHtmlTable(block));
                continue;
            }
            String text = resolveRenderText(block);
            if (text.isBlank() || isHorizontalRuleOnly(text)) {
                continue;
            }
            text = text.replace("₹", "Rs. ");

            if (block.type() == BlockType.PARTY_BLOCK) {
                body.append(renderHtmlPartyBlock(text));
                continue;
            }

            String cssClass = switch (block.type()) {
                case CAUSE_TITLE -> "cause-title";
                case SUBJECT_TITLE -> "subject-title";
                case HEADING -> "heading-block";
                case SIGNATURE -> "signature-block";
                default -> switch (block.align() != null ? block.align() : BlockAlign.JUSTIFY) {
                    case CENTER -> "para-center";
                    case RIGHT -> "para-right";
                    case LEFT -> "para-left";
                    case JUSTIFY -> "para-justify";
                };
            };

            String[] lines = text.replace("\r\n", "\n").split("\n");
            body.append("<div class=\"").append(cssClass).append("\">");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty() || isHorizontalRuleOnly(line)) continue;
                if (i > 0) body.append("<br/>");
                body.append(formatInlineMarkdownHtml(stripHeadingPrefix(line)));
            }
            body.append("</div>\n");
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
                        }
                        .cause-title { text-align: center; font-weight: bold; margin-bottom: 10pt; }
                        .subject-title { text-align: center; font-weight: bold; text-decoration: underline; margin: 12pt 0; }
                        .heading-block { font-weight: bold; margin: 12pt 0 6pt 0; }
                        .signature-block { text-align: right; margin-top: 16pt; }
                        .para-justify { text-align: justify; margin-bottom: 8pt; }
                        .para-left { text-align: left; margin-bottom: 8pt; }
                        .para-center { text-align: center; margin-bottom: 8pt; }
                        .para-right { text-align: right; margin-bottom: 8pt; }
                        .party-table { display: table; width: 100%%; border-collapse: collapse; margin: 6pt 0 10pt 0; }
                        .party-row { display: table-row; }
                        .party-left { display: table-cell; text-align: left; vertical-align: top; }
                        .party-right { display: table-cell; text-align: right; font-weight: bold; vertical-align: bottom; white-space: nowrap; }
                        .party-versus { text-align: center; font-weight: bold; margin: 6pt 0; }
                        .court-table { width: 100%%; border-collapse: collapse; margin: 10pt 0; }
                        .court-table th, .court-table td { border: 1px solid #333333; padding: 5pt 6pt; text-align: left; font-size: %dpt; }
                        .court-table th { font-weight: bold; background-color: #f3f4f6; }
                        .fill-pill { background-color: #fef3c7; font-weight: bold; white-space: nowrap; }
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

    private String renderHtmlTable(DocumentBlock block) {
        TableData td = extractTableData(block);
        if (td.headers().isEmpty() && td.rows().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("<table class=\"court-table\">\n");
        if (!td.headers().isEmpty()) {
            sb.append("<thead><tr>");
            for (String h : td.headers()) {
                String clean = h != null ? h.replace("₹", "Rs. ") : "";
                sb.append("<th>").append(formatInlineMarkdownHtml(clean)).append("</th>");
            }
            sb.append("</tr></thead>\n");
        }
        if (!td.rows().isEmpty()) {
            sb.append("<tbody>\n");
            for (List<String> row : td.rows()) {
                sb.append("<tr>");
                for (int c = 0; c < td.columnCount(); c++) {
                    String val = c < row.size() && row.get(c) != null ? row.get(c).replace("₹", "Rs. ") : "";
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
        Matcher fillMatcher = FILL_SPAN_PATTERN.matcher(text);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (fillMatcher.find()) {
            if (fillMatcher.start() > cursor) {
                out.append(renderMarkdownHtmlSpan(text.substring(cursor, fillMatcher.start())));
            }
            out.append("<span class=\"fill-pill\">").append(escapeXml(fillMatcher.group(1))).append("</span>");
            cursor = fillMatcher.end();
        }
        if (cursor < text.length()) {
            out.append(renderMarkdownHtmlSpan(text.substring(cursor)));
        }
        return out.toString();
    }

    private String renderMarkdownHtmlSpan(String span) {
        Matcher md = INLINE_MARKDOWN_PATTERN.matcher(span);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (md.find()) {
            if (md.start() > cursor) {
                out.append(escapeXml(span.substring(cursor, md.start())));
            }
            String token = md.group(1);
            if (token.startsWith("***") && token.endsWith("***") && token.length() > 6) {
                out.append("<strong><em>").append(escapeXml(token.substring(3, token.length() - 3))).append("</em></strong>");
            } else if (token.startsWith("**") && token.endsWith("**") && token.length() > 4) {
                out.append("<strong>").append(escapeXml(token.substring(2, token.length() - 2))).append("</strong>");
            } else if (token.startsWith("*") && token.endsWith("*") && token.length() > 2) {
                out.append("<em>").append(escapeXml(token.substring(1, token.length() - 1))).append("</em>");
            } else {
                out.append(escapeXml(token));
            }
            cursor = md.end();
        }
        if (cursor < span.length()) {
            out.append(escapeXml(span.substring(cursor)));
        }
        return out.toString();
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

    private String resolveRenderText(DocumentBlock block) {
        if (block.resolvedContent() != null && !block.resolvedContent().isBlank()) {
            return block.resolvedContent();
        }
        return block.rawContent() != null ? block.rawContent() : "";
    }

    private boolean isHorizontalRuleOnly(String line) {
        return line.replaceAll("\\s+", "").matches("^-{3,}$|^\\*{3,}$|^_{3,}$");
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
