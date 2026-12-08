package com.app.refirm.templates;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.CourtDraftExportService;
import com.app.refirm.templates.service.CourtDraftExportService.ExportedDocument;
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
}
