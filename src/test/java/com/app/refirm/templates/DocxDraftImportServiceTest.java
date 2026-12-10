package com.app.refirm.templates;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.DocxDraftImportService;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3B: Thread-Safe .docx Import, Structure Parsing & R2 Archival Tests")
class DocxDraftImportServiceTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceStoragePort storagePort;
    private DocxDraftImportService importService;

    private final UUID workspaceId = UUID.randomUUID();
    private final String clerkUserId = "user_docx_import";

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        storagePort = mock(WorkspaceStoragePort.class);

        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        importService = new DocxDraftImportService(
                workspaceRepository, draftRepository, null, new DocumentBlockRenderer(), storagePort, null
        );
    }

    @Test
    void parsesParagraphsFormattingAndTablesInOrderAndSkipsR2WhenUnconfigured() throws Exception {
        byte[] docxBytes = buildSampleCourtDocx();
        when(storagePort.isConfigured()).thenReturn(false);

        WorkspaceDraft draft = importService.importDocxBytes(
                workspaceId, clerkUserId, docxBytes, "HC_Writ_Draft.docx", null, null
        );

        assertEquals(DraftSourceType.IMPORTED_DOCX, draft.getSourceType());
        assertNull(draft.getTemplateId());
        assertEquals("HC_Writ_Draft", draft.getTitle());
        assertEquals(CourtFormatProfile.HC_A4, draft.getCourtFormatProfile(), "Should auto-detect High Court profile");
        assertNull(draft.getSourceStorageObjectKey());
        verify(storagePort, never()).putObjectBytes(anyString(), anyString(), any());

        assertEquals(4, draft.getDocumentBlocks().size());
        assertEquals(BlockType.CAUSE_TITLE, draft.getDocumentBlocks().get(0).type());
        assertEquals(BlockType.PARTY_BLOCK, draft.getDocumentBlocks().get(1).type());
        assertEquals(BlockType.PARAGRAPH, draft.getDocumentBlocks().get(2).type());
        assertTrue(draft.getDocumentBlocks().get(2).rawContent().contains("**Petitioner**"));
        assertTrue(draft.getDocumentBlocks().get(2).rawContent().contains("*urgent relief*"));

        var tableBlock = draft.getDocumentBlocks().get(3);
        assertEquals(BlockType.TABLE, tableBlock.type());
        assertTrue(draft.getRenderedMarkdown().contains("| Date | Event |"));
        assertTrue(draft.getRenderedMarkdown().contains("| 12.01.2026 | Notice issued |"));
    }

    @Test
    void archivesDocxToPrivateR2WhenConfigured() throws Exception {
        byte[] docxBytes = buildSampleCourtDocx();
        when(storagePort.isConfigured()).thenReturn(true);

        WorkspaceDraft draft = importService.importDocxBytes(
                workspaceId, clerkUserId, docxBytes, "Petition Draft.docx", "Writ Petition", CourtFormatProfile.SC_A4
        );

        assertEquals("Writ Petition", draft.getTitle());
        assertEquals(CourtFormatProfile.SC_A4, draft.getCourtFormatProfile());
        assertNotNull(draft.getSourceStorageObjectKey());
        assertTrue(draft.getSourceStorageObjectKey().startsWith("workspaces/" + workspaceId + "/drafts/"));
        verify(storagePort).putObjectBytes(eq(draft.getSourceStorageObjectKey()), anyString(), eq(docxBytes));
    }

    @Test
    void rejectsLegacyDocMissingDocumentXmlAndZipBombWithoutMutatingZipSecureFile() throws Exception {
        double ratioBefore = ZipSecureFile.getMinInflateRatio();

        // 1. Legacy OLE2 .doc bytes
        byte[] legacyDoc = new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0x01, 0x02, 0x03, 0x04};
        ResponseStatusException oleEx = assertThrows(ResponseStatusException.class,
                () -> importService.importDocxBytes(workspaceId, clerkUserId, legacyDoc, "old.doc", null, null));
        assertEquals(HttpStatus.BAD_REQUEST, oleEx.getStatusCode());

        // 2. ZIP missing word/document.xml
        ByteArrayOutputStream noXmlZip = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(noXmlZip)) {
            zos.putNextEntry(new ZipEntry("random.txt"));
            zos.write("hello".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        ResponseStatusException missingXmlEx = assertThrows(ResponseStatusException.class,
                () -> importService.importDocxBytes(workspaceId, clerkUserId, noXmlZip.toByteArray(), "bad.docx", null, null));
        assertEquals(HttpStatus.BAD_REQUEST, missingXmlEx.getStatusCode());

        // 3. Zip bomb (>100:1 compression ratio on highly repetitive zeros)
        ByteArrayOutputStream zipBomb = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(zipBomb)) {
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            byte[] zeros = new byte[512 * 1024]; // 512 KB compresses to ~600 bytes (> 800:1)
            zos.write(zeros);
            zos.closeEntry();
        }
        ResponseStatusException bombEx = assertThrows(ResponseStatusException.class,
                () -> importService.importDocxBytes(workspaceId, clerkUserId, zipBomb.toByteArray(), "bomb.docx", null, null));
        assertEquals(HttpStatus.BAD_REQUEST, bombEx.getStatusCode());

        assertEquals(ratioBefore, ZipSecureFile.getMinInflateRatio(), "JVM-global ZipSecureFile ratio must stay untouched");
    }

    private byte[] buildSampleCourtDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph cause = doc.createParagraph();
            cause.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun causeRun = cause.createRun();
            causeRun.setBold(true);
            causeRun.setText("BEFORE THE HON'BLE HIGH COURT OF DELHI AT NEW DELHI");

            XWPFParagraph party = doc.createParagraph();
            party.setAlignment(ParagraphAlignment.RIGHT);
            party.createRun().setText("Rohan Verma ...PETITIONER");

            XWPFParagraph para = doc.createParagraph();
            para.createRun().setText("The ");
            XWPFRun boldRun = para.createRun();
            boldRun.setBold(true);
            boldRun.setText("Petitioner");
            para.createRun().setText(" seeks ");
            XWPFRun italicRun = para.createRun();
            italicRun.setItalic(true);
            italicRun.setText("urgent relief");
            para.createRun().setText(" against impugned order.");

            XWPFTable table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("Date");
            table.getRow(0).getCell(1).setText("Event");
            table.getRow(1).getCell(0).setText("12.01.2026");
            table.getRow(1).getCell(1).setText("Notice issued");

            doc.write(out);
            return out.toByteArray();
        }
    }
}
