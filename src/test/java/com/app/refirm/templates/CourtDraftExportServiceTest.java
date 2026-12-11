package com.app.refirm.templates;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.CourtDraftExportService;
import com.app.refirm.templates.service.CourtDraftExportService.CourtFormatSpec;
import com.app.refirm.templates.service.CourtDraftExportService.ExportedDocument;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHighlightColor;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3B: Native CourtDraftExportService (SC_A4 / HC_LEGAL DOCX & PDF) Tests")
class CourtDraftExportServiceTest {

    private WorkspaceDraftRepository draftRepository;
    private CourtDraftExportService exportService;

    private final UUID workspaceId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final String clerkUserId = "user_export_3b";
    private WorkspaceDraft draft;

    @BeforeEach
    void setUp() {
        draftRepository = mock(WorkspaceDraftRepository.class);
        exportService = new CourtDraftExportService(draftRepository);

        draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTitle("Special Leave Petition / Writ Application");
        draft.setCourtFormatProfile(CourtFormatProfile.SC_A4);
        draft.setDocumentBlocks(List.of(
                new DocumentBlock("blk_00", BlockType.CAUSE_TITLE, BlockRole.HEADER, null, "Cause Title",
                        BlockAlign.CENTER, false, BlockStatus.STATIC,
                        "# IN THE SUPREME COURT OF INDIA", "IN THE SUPREME COURT OF INDIA", List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_01", BlockType.PARTY_BLOCK, BlockRole.PARTIES, null, "Parties",
                        BlockAlign.LEFT, false, BlockStatus.STATIC,
                        "Sunita Rao ...PETITIONER(S)\nVERSUS\nQuickCart Ltd. ...RESPONDENT(S)",
                        "Sunita Rao ...PETITIONER(S)\nVERSUS\nQuickCart Ltd. ...RESPONDENT(S)",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_02", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, "Facts",
                        BlockAlign.JUSTIFY, false, BlockStatus.STATIC,
                        "Petitioner claims **damages** with *urgency* for FIR [FILL: FIR Number] valuing ₹5,00,000/-.",
                        "Petitioner claims **damages** with *urgency* for FIR [FILL: FIR Number] valuing ₹5,00,000/-.",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_03", BlockType.TABLE, BlockRole.BOILERPLATE, null, "List of Dates",
                        BlockAlign.LEFT, false, BlockStatus.STATIC,
                        "| Date | Particulars |\n| --- | --- |\n| 01.02.2026 | Impugned order passed |",
                        "| Date | Particulars |\n| --- | --- |\n| 01.02.2026 | Impugned order passed |",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_04", BlockType.SIGNATURE, BlockRole.CLOSING, null, "Signature",
                        BlockAlign.RIGHT, false, BlockStatus.STATIC,
                        "Advocate-on-Record for Petitioner", "Advocate-on-Record for Petitioner",
                        List.of(), List.of(), Map.of())
        ));

        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
    }

    @Test
    void exportsDocxWithSupremeCourtGeometryNativeTableTabsHighlightsAndZeroAsterisks() throws Exception {
        ExportedDocument exported = exportService.exportToDocx(workspaceId, draftId, clerkUserId, null);
        assertTrue(exported.safeFilename().endsWith(".docx"));

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(exported.bytes()))) {
            CTSectPr sectPr = doc.getDocument().getBody().getSectPr();
            assertNotNull(sectPr);
            assertEquals(BigInteger.valueOf(11906), sectPr.getPgSz().getW());
            assertEquals(BigInteger.valueOf(16838), sectPr.getPgSz().getH());
            assertEquals(BigInteger.valueOf(2268), sectPr.getPgMar().getLeft());
            assertEquals(BigInteger.valueOf(2268), sectPr.getPgMar().getRight());
            assertEquals(BigInteger.valueOf(1134), sectPr.getPgMar().getTop());
            assertEquals(BigInteger.valueOf(1134), sectPr.getPgMar().getBottom());

            assertEquals(1, doc.getTables().size(), "Expected native XWPFTable");
            assertEquals("Impugned order passed", doc.getTables().get(0).getRow(1).getCell(1).getText());

            boolean foundBoldDamages = false;
            boolean foundItalicUrgency = false;
            boolean foundYellowFill = false;
            boolean foundRupee = false;
            StringBuilder fullText = new StringBuilder();

            for (XWPFParagraph p : doc.getParagraphs()) {
                for (XWPFRun run : p.getRuns()) {
                    String t = run.text();
                    if (t == null) continue;
                    fullText.append(t);
                    if (t.contains("damages") && run.isBold()) foundBoldDamages = true;
                    if (t.contains("urgency") && run.isItalic()) foundItalicUrgency = true;
                    if (t.contains("[FILL: FIR Number]") && run.getCTR().isSetRPr() && !run.getCTR().getRPr().getHighlightList().isEmpty()) {
                        if (STHighlightColor.YELLOW.equals(run.getCTR().getRPr().getHighlightList().get(0).getVal())) {
                            foundYellowFill = true;
                        }
                    }
                    if (t.contains("₹5,00,000/-")) foundRupee = true;
                }
            }

            assertFalse(fullText.toString().contains("**"), "Raw markdown bold asterisks must not leak into DOCX");
            assertTrue(foundBoldDamages, "**damages** must render as bold XWPFRun");
            assertTrue(foundItalicUrgency, "*urgency* must render as italic XWPFRun");
            assertTrue(foundYellowFill, "[FILL: FIR Number] must carry yellow highlight");
            assertTrue(foundRupee, "DOCX should preserve native Rupee symbol");
        }
    }

    @Test
    void exportsHighCourtLegalSizeDocxAndCourtFormattedPdfWithRsSafety() throws Exception {
        ExportedDocument hcLegalDocx = exportService.exportToDocx(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_LEGAL);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(hcLegalDocx.bytes()))) {
            CTSectPr sectPr = doc.getDocument().getBody().getSectPr();
            assertEquals(BigInteger.valueOf(12240), sectPr.getPgSz().getW());
            assertEquals(BigInteger.valueOf(20160), sectPr.getPgSz().getH());
            assertEquals(BigInteger.valueOf(2520), sectPr.getPgMar().getLeft());
        }

        ExportedDocument pdf = exportService.exportToPdf(workspaceId, draftId, clerkUserId, CourtFormatProfile.SC_A4);
        assertTrue(pdf.safeFilename().endsWith(".pdf"));
        assertTrue(pdf.bytes().length > 1000);
        assertEquals("%PDF-", new String(pdf.bytes(), 0, 5));

        try (PDDocument pdDoc = PDDocument.load(pdf.bytes())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String extracted = stripper.getText(pdDoc).replaceAll("\\s+", " ");
            assertTrue(extracted.contains("IN THE SUPREME COURT OF INDIA"), "Actual PDF text: " + extracted);
            assertTrue(extracted.contains("Impugned order passed"), "Actual PDF text: " + extracted);
            assertTrue(extracted.contains("[FILL: FIR Number]"), "Actual PDF text: " + extracted);
            assertTrue(extracted.contains("Rs. 5,00,000/-"), "Actual PDF text: " + extracted);
            assertFalse(extracted.contains("**"), "Raw asterisks must not appear in PDF: " + extracted);
        }
    }

    @Test
    @DisplayName("Gate A Polish: Strips **[FILL:]** asterisks, protects blank underscores, and uppercases ALL-CAPS headers")
    void exportPolishStripsFillAsterisksPreservesBlanksAndNormalizesAllCapsHeaders() throws Exception {
        DocumentBlock header = new DocumentBlock(
                "blk_header", DocumentBlock.BlockType.CAUSE_TITLE, DocumentBlock.BlockRole.HEADER, null, null,
                DocumentBlock.BlockAlign.CENTER, true, DocumentBlock.BlockStatus.STATIC,
                "BEFORE THE HON'BLE {{FACT:court_name}}\nAPPLICATION NO. ______ OF 20____",
                "BEFORE THE HON'BLE High Court of Punjab and Haryana\nAPPLICATION NO. ______ OF 20____",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock party = new DocumentBlock(
                "blk_party", DocumentBlock.BlockType.PARTY_BLOCK, DocumentBlock.BlockRole.PARTIES, null, null,
                DocumentBlock.BlockAlign.LEFT, true, DocumentBlock.BlockStatus.STATIC,
                "**[FILL: Applicant Name]** VERSUS **[FILL: Prosecuting State]**",
                "**[FILL: Applicant Name]** VERSUS **[FILL: Prosecuting State]**",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock body = new DocumentBlock(
                "blk_body", DocumentBlock.BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY, "grounds", "Grounds",
                DocumentBlock.BlockAlign.JUSTIFY, false, DocumentBlock.BlockStatus.READY,
                "1. Relying on [2020] 2 S.C.R. 1.\n\n2. Paragraph two follows with spacing.",
                "1. Relying on [2020] 2 S.C.R. 1.\n\n2. Paragraph two follows with spacing.",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock placeDate = new DocumentBlock(
                "blk_pd", DocumentBlock.BlockType.PARAGRAPH, DocumentBlock.BlockRole.CLOSING, null, null,
                DocumentBlock.BlockAlign.LEFT, true, DocumentBlock.BlockStatus.STATIC,
                "**Place:** Chandigarh\n**Date:** 09 Dec 2026",
                "**Place:** Chandigarh\n**Date:** 09 Dec 2026",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock sig = new DocumentBlock(
                "blk_sig", DocumentBlock.BlockType.SIGNATURE, DocumentBlock.BlockRole.CLOSING, null, null,
                DocumentBlock.BlockAlign.RIGHT, true, DocumentBlock.BlockStatus.STATIC,
                "Filed Through: Advocate for the Applicant (Enrolment No.: ________)",
                "Filed Through: Advocate for the Applicant (Enrolment No.: ________)",
                List.of(), List.of(), Map.of()
        );

        DocumentBlock annexHeading = new DocumentBlock(
                "blk_annexures_heading", DocumentBlock.BlockType.HEADING, DocumentBlock.BlockRole.CLOSING, null, "LIST OF ANNEXURES",
                DocumentBlock.BlockAlign.CENTER, false, DocumentBlock.BlockStatus.STATIC,
                "### LIST OF ANNEXURES", "### LIST OF ANNEXURES",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock annexTable = new DocumentBlock(
                "blk_annexures_index", DocumentBlock.BlockType.TABLE, DocumentBlock.BlockRole.CLOSING, null, "List of Annexures",
                DocumentBlock.BlockAlign.LEFT, false, DocumentBlock.BlockStatus.STATIC,
                "| Annexure | Document Particulars | Pages |\n| --- | --- | --- |\n| **Annexure P-1** | FIR_131_2024_Sadar_Ahmedgarh.txt — FIR summary | 1 page |",
                "| Annexure | Document Particulars | Pages |\n| --- | --- | --- |\n| **Annexure P-1** | FIR_131_2024_Sadar_Ahmedgarh.txt — FIR summary | 1 page |",
                List.of(), List.of(), Map.of(
                        "headers", List.of("Annexure", "Document Particulars", "Pages"),
                        "rows", List.of(List.of("**Annexure P-1**", "FIR_131_2024_Sadar_Ahmedgarh.txt — FIR summary", "1 page"))
                )
        );

        WorkspaceDraft polishDraft = new WorkspaceDraft();
        polishDraft.setDraftId(draftId);
        polishDraft.setWorkspaceId(workspaceId);
        polishDraft.setClerkUserId(clerkUserId);
        polishDraft.setTitle("Gate A Polish Typography Test");
        polishDraft.setCourtFormatProfile(CourtFormatProfile.HC_A4);
        polishDraft.setDocumentBlocks(List.of(header, party, body, placeDate, sig, annexHeading, annexTable));
        polishDraft.setRenderedMarkdown("");
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(polishDraft));

        ExportedDocument docx = exportService.exportToDocx(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx.bytes()))) {
            StringBuilder fullDocxText = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
                fullDocxText.append(p.getText()).append('\n');
            }
            String txt = fullDocxText.toString();
            assertFalse(txt.contains("**"), "Raw ** leaked into DOCX: " + txt);
            assertTrue(txt.contains("BEFORE THE HON'BLE HIGH COURT OF PUNJAB AND HARYANA"), "Header must normalize case: " + txt);
            assertTrue(txt.contains("APPLICATION NO. ______ OF 20____"), "Underscore blanks dropped in DOCX: " + txt);
            assertTrue(txt.contains("Enrolment No.: ________"), "Enrolment blank dropped in DOCX: " + txt);
            assertTrue(txt.contains("[FILL: Applicant Name]"), txt);
        }

        ExportedDocument pdf = exportService.exportToPdf(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (PDDocument pdDoc = PDDocument.load(pdf.bytes())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String extracted = stripper.getText(pdDoc).replaceAll("\\s+", " ");
            assertFalse(extracted.contains("**"), "Raw ** leaked into PDF: " + extracted);
            assertTrue(extracted.contains("BEFORE THE HON'BLE HIGH COURT OF PUNJAB AND HARYANA"), extracted);
            assertTrue(extracted.contains("APPLICATION NO. ______ OF 20____"), extracted);
            assertTrue(extracted.contains("Enrolment No.: ________"), extracted);
            assertTrue(extracted.contains("[FILL: Applicant Name]"), extracted);
            assertTrue(extracted.contains("[2020] 2 S.C.R. 1"), extracted);
            assertTrue(extracted.contains("LIST OF ANNEXURES"), extracted);
            assertTrue(extracted.contains("Annexure P-1"), extracted);
            assertTrue(extracted.contains("Document Particulars"), extracted);
        }
    }

    @Test
    @DisplayName("Universal Export: Inline Markdown pipe tables convert cleanly to bordered HTML/POI tables & preserve blanks/page breaks")
    void universalPipeTablesUnderscoreBlanksAndAffidavitPageBreaks() throws Exception {
        DocumentBlock header = new DocumentBlock(
                "B00", BlockType.CAUSE_TITLE, BlockRole.HEADER, null, null, BlockAlign.CENTER, false, BlockStatus.STATIC,
                "# BEFORE THE HON'BLE HIGH COURT OF JUDICATURE AT BOMBAY\n**COMMERCIAL SUIT NO. ________ OF 20____**",
                "# BEFORE THE HON'BLE HIGH COURT OF JUDICATURE AT BOMBAY\n**COMMERCIAL SUIT NO. ________ OF 20____**",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock party = new DocumentBlock(
                "B01", BlockType.PARTY_BLOCK, BlockRole.PARTIES, null, null, BlockAlign.LEFT, false, BlockStatus.STATIC,
                "**IN THE MATTER OF:**\n\nAlpha Traders ...PLAINTIFF\n**VERSUS**\nBeta Logistics Pvt. Ltd. ...DEFENDANT",
                "**IN THE MATTER OF:**\n\nAlpha Traders ...PLAINTIFF\n**VERSUS**\nBeta Logistics Pvt. Ltd. ...DEFENDANT",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock bodyWithPipeTable = new DocumentBlock(
                "B02", BlockType.AI_SECTION, BlockRole.AI_BODY, "claims", "Claim Schedule", BlockAlign.JUSTIFY, false, BlockStatus.READY,
                "1. The Defendant defaulted on the following invoices:\n\n| Annexure | Document Particulars | Amount |\n| --- | --- | --- |\n| **Annexure P-1** | True copy of Ledger Account | ₹18,50,000 |\n\n2. Total claim stands at ₹18,50,000/-.",
                "1. The Defendant defaulted on the following invoices:\n\n| Annexure | Document Particulars | Amount |\n| --- | --- | --- |\n| **Annexure P-1** | True copy of Ledger Account | ₹18,50,000 |\n\n2. Total claim stands at ₹18,50,000/-.",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock sig = new DocumentBlock(
                "B03", BlockType.SIGNATURE, BlockRole.CLOSING, null, null, BlockAlign.RIGHT, false, BlockStatus.STATIC,
                "___________________________\n**PLAINTIFF**\nFiled Through: Advocate for the Plaintiff (Enrolment No.: ________)",
                "___________________________\n**PLAINTIFF**\nFiled Through: Advocate for the Plaintiff (Enrolment No.: ________)",
                List.of(), List.of(), Map.of()
        );
        DocumentBlock affidavit = new DocumentBlock(
                "B04", BlockType.AFFIDAVIT, BlockRole.CLOSING, null, "Affidavit", BlockAlign.JUSTIFY, false, BlockStatus.STATIC,
                "### AFFIDAVIT\nI, Director of Alpha Traders, solemnly affirm and declare on oath that paragraphs 1 to 2 are true.",
                "### AFFIDAVIT\nI, Director of Alpha Traders, solemnly affirm and declare on oath that paragraphs 1 to 2 are true.",
                List.of(), List.of(), Map.of()
        );

        String xhtml = exportService.buildCourtXhtml(List.of(header, party, bodyWithPipeTable, sig, affidavit), CourtFormatSpec.forProfile(CourtFormatProfile.HC_A4));
        assertFalse(xhtml.contains("class=\"blank-line\""), "Should not wrap blanks in separate span boxes");
        assertTrue(xhtml.contains("<table class=\"court-table\">"), "Inline pipe table must render as HTML table");
        assertTrue(xhtml.contains("page-break-before"), "Post-pleading AFFIDAVIT (blockIndex > 0) must start on fresh page");

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTitle("Universal Pipe Table and Blank Check");
        draft.setCourtFormatProfile(CourtFormatProfile.HC_A4);
        draft.setDocumentBlocks(List.of(header, party, bodyWithPipeTable, sig, affidavit));
        draft.setRenderedMarkdown("");
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        ExportedDocument docx = exportService.exportToDocx(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (XWPFDocument xDoc = new XWPFDocument(new ByteArrayInputStream(docx.bytes()))) {
            assertEquals(1, xDoc.getTables().size(), "Inline Markdown pipe table must become real POI XWPFTable");
            StringBuilder docxTxt = new StringBuilder();
            for (XWPFParagraph p : xDoc.getParagraphs()) docxTxt.append(p.getText()).append('\n');
            for (XWPFTable t : xDoc.getTables()) docxTxt.append(t.getText()).append('\n');
            assertFalse(docxTxt.toString().contains("| ---"), "Raw Markdown pipe separator leaked into DOCX");
            assertTrue(docxTxt.toString().contains("₹18,50,000"), "DOCX must preserve ₹ currency symbol");
            assertTrue(docxTxt.toString().contains("COMMERCIAL SUIT NO. ________ OF 20____"));
            assertTrue(docxTxt.toString().contains("Filed Through: Advocate for the Plaintiff (Enrolment No.: ________)"));
        }

        ExportedDocument pdf = exportService.exportToPdf(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (PDDocument pdDoc = PDDocument.load(pdf.bytes())) {
            assertEquals(2, pdDoc.getNumberOfPages(), "AFFIDAVIT at blockIndex > 0 should cleanly break to page 2 without orphan");
            PDFTextStripper defaultStripper = new PDFTextStripper();
            String page1Stream = defaultStripper.getText(pdDoc).replaceAll("\\s+", " ");
            assertFalse(page1Stream.contains("|"), "Literal | pipe characters must not appear in PDF");
            assertTrue(page1Stream.contains("COMMERCIAL SUIT NO. ________ OF 20____"),
                    "Stream-order PDF text must preserve blanks in-place: " + page1Stream);
            assertTrue(page1Stream.contains("Enrolment No.: ________)"),
                    "Enrolment blank and closing paren must not clip in PDF: " + page1Stream);
            assertTrue(page1Stream.contains("Rs. 18,50,000"), "PDF must normalize ₹ to Rs.");

            defaultStripper.setStartPage(2);
            defaultStripper.setEndPage(2);
            String page2Text = defaultStripper.getText(pdDoc);
            assertTrue(page2Text.contains("AFFIDAVIT") && page2Text.contains("I, Director of Alpha Traders"),
                    "AFFIDAVIT heading and body must stay together on Page 2");
        }

        // Standalone affidavit as block 0 MUST NOT emit blank Page 1
        WorkspaceDraft standaloneAffidavit = new WorkspaceDraft();
        standaloneAffidavit.setDraftId(draftId);
        standaloneAffidavit.setWorkspaceId(workspaceId);
        standaloneAffidavit.setClerkUserId(clerkUserId);
        standaloneAffidavit.setTitle("Standalone Affidavit Check");
        standaloneAffidavit.setCourtFormatProfile(CourtFormatProfile.HC_A4);
        standaloneAffidavit.setDocumentBlocks(List.of(affidavit));
        standaloneAffidavit.setRenderedMarkdown("");
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(standaloneAffidavit));

        ExportedDocument standalonePdf = exportService.exportToPdf(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (PDDocument pdStandalone = PDDocument.load(standalonePdf.bytes())) {
            assertEquals(1, pdStandalone.getNumberOfPages(), "Standalone AFFIDAVIT at blockIndex 0 must NOT emit blank Page 1");
        }

        // Annexure Particulars hygiene check
        WorkspaceDocument firDoc = new WorkspaceDocument();
        firDoc.setFileName("FIR_131_2024_Sadar_Ahmedgarh.txt");
        WorkspaceDocument medDoc = new WorkspaceDocument();
        medDoc.setFileName("Medical_And_Undertaking_Record.txt");
        String firParticular = HybridTemplateDraftService.formatAnnexureParticulars(firDoc, 1);
        String medParticular = HybridTemplateDraftService.formatAnnexureParticulars(medDoc, 2);
        assertEquals("True copy of FIR No. 131 (2024) - Sadar Ahmedgarh", firParticular);
        assertEquals("True copy of Medical And Undertaking Record", medParticular);
        assertFalse(firParticular.contains(".txt") || firParticular.contains("_") || firParticular.contains("..."));
        assertFalse(medParticular.contains(".txt") || medParticular.contains("_") || medParticular.contains("..."));
    }

    @Test
    @DisplayName("Launch Hardening: DEPONENT stays SIGNATURE, WinAnsi dashes/money safe, city deduped, and bold party role right-aligned")
    void launchReadinessDeponentSignatureWinAnsiMoneyAndPartyAlignment() throws Exception {
        TemplateRegistryService reg = new TemplateRegistryService(new ObjectMapper());
        reg.loadTemplates();
        TemplateManifest baseManifest = reg.findTemplate("tax_gst_sec107_first_appeal").orElseThrow();
        TemplateManifest customManifest = baseManifest.withSkeletonMarkdown(
                "# BEFORE THE HON'BLE COMMISSIONER OF CENTRAL TAX (APPEALS), BENGALURU AT BENGALURU\n\n"
                        + "**IN THE MATTER OF:**\n\n"
                        + "**Rohan Deshmukh**\n...**COMPLAINANT**\n\n"
                        + "**VERSUS**\n\n"
                        + "**Meridian Electronics Pvt. Ltd.**\n...**OPPOSITE PARTY**\n\n"
                        + "### FACTS\n"
                        + "Claim sum is Rs. 18,50,000 /- pursuant to contract — dated 10.12.2024.\n\n"
                        + "### VERIFICATION\nVerified at Bengaluru on 10.12.2026.\n\n"
                        + "___________________________\n**DEPONENT**"
        );
        TemplateToBlockParser parser = new TemplateToBlockParser();
        List<DocumentBlock> parsed = parser.parseSkeleton(customManifest);
        DocumentBlock deponentSig = parsed.get(parsed.size() - 1);
        assertEquals(BlockType.SIGNATURE, deponentSig.type(), "DEPONENT block must classify as SIGNATURE, never AFFIDAVIT");

        String xhtml = exportService.buildCourtXhtml(parsed, CourtFormatSpec.forProfile(CourtFormatProfile.HC_A4));
        assertTrue(xhtml.contains("BENGALURU</h1>") || !xhtml.contains("BENGALURU AT BENGALURU"),
                "Duplicate AT <City> in cause title must deduplicate: " + xhtml);
        assertTrue(xhtml.contains("class=\"nowrap-money\" style=\"white-space: nowrap;\">Rs. 18,50,000/-</span>"),
                "PDF money token must normalize stray space before /- inside nowrap-money without Unicode WJ: " + xhtml);
        assertFalse(xhtml.contains("\u2014"), "PDF XHTML must not contain WinAnsi-unsafe em-dash");
        assertFalse(xhtml.contains("\u2060"), "PDF XHTML must not contain WinAnsi-unsafe Word Joiner");
        assertTrue(xhtml.contains("party-right\">...<strong>COMPLAINANT</strong>"),
                "Bold party role marker ...**COMPLAINANT** must right-align");

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTitle("Deponent Compact Pagination Check");
        draft.setCourtFormatProfile(CourtFormatProfile.HC_A4);
        draft.setDocumentBlocks(parsed);
        draft.setRenderedMarkdown("");
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        ExportedDocument pdf = exportService.exportToPdf(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (PDDocument pdDoc = PDDocument.load(pdf.bytes())) {
            assertEquals(1, pdDoc.getNumberOfPages(), "VERIFICATION + DEPONENT must not trigger a bogus page break");
            String text = new PDFTextStripper().getText(pdDoc).replaceAll("\\s+", " ");
            assertFalse(text.contains("BENGALURU AT BENGALURU"));
            assertTrue(text.contains("Rs. 18,50,000/-"));
            assertTrue(text.contains("contract - dated"));
        }
    }

    @Test
    @DisplayName("Surgical Patch: WinAnsi quotes/ellipsis/WJ, uppercase RS. nowrap without interleaving, DOCX ₹ intact, and multi-block <=900 char VERIFICATION together")
    void winAnsiSmartPunctuationUppercaseRsNowrapAndVerificationKeepTogether() throws Exception {
        String rawSample = "Applicant\u2019s \u201Cclaim\u201D \u2014 wait\u2026 \u2022 bullet\u200B\u2060 cost \u20B9500";
        String normalizedPdf = CourtDraftExportService.sanitizeForPdfWinAnsi(rawSample);
        assertEquals("Applicant's \"claim\" - wait... - bullet cost Rs. 500", normalizedPdf);

        TemplateRegistryService reg = new TemplateRegistryService(new ObjectMapper());
        reg.loadTemplates();
        TemplateManifest m = reg.findTemplate("civil_money_recovery_plaint_cpc").orElseThrow().withSkeletonMarkdown(
                "# BEFORE THE HON'BLE DISTRICT JUDGE (COMMERCIAL COURT), NEW DELHI\n\n"
                        + "**FOR RECOVERY OF RS. 18,50,000/- ALONG WITH INTEREST**\n\n"
                        + "**IN THE MATTER OF:**\n\nAlpha Traders ...PLAINTIFF\n**VERSUS**\nBeta Corp ...DEFENDANT\n\n"
                        + "### FACTS\n"
                        + "The Applicant\u2019s demand notice dated \u201C10.12.2024\u201D records dues of ₹18,50,000/- arising out of Section $2(7)(i)$ & $18\\%$ terms\u2026\n\n"
                        + "### VERIFICATION\n"
                        + "I, Anil Kulkarni, verify that the contents above are true to my knowledge.\n\n"
                        + "Verified at New Delhi on 11 December 2026.\n\n"
                        + "___________________________\n**DEPONENT**"
        );
        List<DocumentBlock> blocks = new TemplateToBlockParser().parseSkeleton(m);
        String xhtml = exportService.buildCourtXhtml(blocks, CourtFormatSpec.forProfile(CourtFormatProfile.HC_A4));
        assertTrue(xhtml.contains("<span class=\"nowrap-money\" style=\"white-space: nowrap;\">RS. 18,50,000/-</span>"),
                "Uppercase RS. must be wrapped in pure inline nowrap span: " + xhtml);
        assertFalse(xhtml.contains("display: inline-block"), "Must never use inline-block inside nowrap money spans");
        assertTrue(xhtml.contains("Section 2(7)(i) &amp; 18%"), "Export must unwrap stray LaTeX delimiters safely: " + xhtml);
        assertTrue(xhtml.contains("<div class=\"keep-together\">\n<div class=\"heading-block heading-center\">VERIFICATION</div>"), "Short multi-block VERIFICATION + DEPONENT must wrap inside keep-together: " + xhtml);

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTitle("Uppercase RS and WinAnsi Test");
        draft.setCourtFormatProfile(CourtFormatProfile.HC_A4);
        draft.setDocumentBlocks(blocks);
        draft.setRenderedMarkdown("");
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        ExportedDocument docx = exportService.exportToDocx(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (XWPFDocument xDoc = new XWPFDocument(new ByteArrayInputStream(docx.bytes()))) {
            StringBuilder docxTxt = new StringBuilder();
            for (XWPFParagraph p : xDoc.getParagraphs()) docxTxt.append(p.getText()).append('\n');
            assertTrue(docxTxt.toString().contains("₹18,50,000/-"), "DOCX must keep native ₹ symbol: " + docxTxt);
            assertFalse(docxTxt.toString().contains("$2(7)(i)$"), "DOCX must also strip LaTeX delimiters");
        }

        ExportedDocument pdf = exportService.exportToPdf(workspaceId, draftId, clerkUserId, CourtFormatProfile.HC_A4);
        try (PDDocument pdDoc = PDDocument.load(pdf.bytes())) {
            PDFTextStripper sortedStripper = new PDFTextStripper();
            sortedStripper.setSortByPosition(true);
            String sortedRaw = sortedStripper.getText(pdDoc);
            assertTrue(sortedRaw.contains("RS. 18,50,000/-"),
                    "RS. 18,50,000/- must stay unbroken on one line in PDF without splitting /- onto next line: " + sortedRaw);
            String sorted = sortedRaw.replaceAll("\\s+", " ");
            assertTrue(sorted.contains("FOR RECOVERY OF RS. 18,50,000/- ALONG WITH INTEREST"),
                    "Visual-order PDF text must keep RS. 18,50,000/- cleanly in place: " + sorted);
            assertTrue(sorted.contains("Applicant's demand notice dated \"10.12.2024\""));
            assertFalse(sorted.contains("$2(7)(i)$"));
        }

        // Overlong verification (> 900 chars) must NOT wrap in .keep-together
        String longVerification = "### VERIFICATION\n" + "Verified detail sentence. ".repeat(45);
        TemplateManifest longManifest = m.withSkeletonMarkdown(
                "# BEFORE THE HON'BLE COURT\n\n" + longVerification + "\n\nVerified at Delhi.\n\n___________________________\n**DEPONENT**"
        );
        String longXhtml = exportService.buildCourtXhtml(new TemplateToBlockParser().parseSkeleton(longManifest), CourtFormatSpec.forProfile(CourtFormatProfile.HC_A4));
        assertFalse(longXhtml.contains("<div class=\"keep-together\">\n<p class=\"heading-block\">VERIFICATION"),
                "Verification exceeding 900 chars must not wrap inside keep-together");
    }
}
