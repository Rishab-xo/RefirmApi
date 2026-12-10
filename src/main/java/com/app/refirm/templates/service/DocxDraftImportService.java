package com.app.refirm.templates.service;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.apache.poi.xwpf.usermodel.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Security-hardened {@code .docx} importer parsing Apache POI paragraphs and tables into
 * canonical {@link DocumentBlock} arrays without mutating JVM-global {@code ZipSecureFile} settings.
 */
@Service
public class DocxDraftImportService {

    private static final Logger log = LoggerFactory.getLogger(DocxDraftImportService.class);

    public static final long MAX_DOCX_UPLOAD_BYTES = 15L * 1024 * 1024; // 15 MB
    public static final int MAX_ZIP_ENTRIES = 500;
    public static final long MAX_UNCOMPRESSED_BYTES = 50L * 1024 * 1024; // 50 MB
    public static final double MAX_INFLATE_RATIO = 100.0;

    private static final Pattern COURT_HEADER_KEYWORDS = Pattern.compile(
            "(?i)(?:BEFORE THE HON'BLE|IN THE COURT OF|IN THE HIGH COURT|IN THE SUPREME COURT|WRIT PETITION|CRIMINAL MISCELLANEOUS|ORIGINAL APPLICATION|CONSUMER COMPLAINT|SPECIAL LEAVE)"
    );
    private static final Pattern PARTY_KEYWORDS = Pattern.compile(
            "(?i)(?:\\bIN THE MATTER OF:?\\b|\\bVERSUS\\b|\\bBETWEEN:?\\b|\\.\\.\\.(?:PETITIONER|RESPONDENT|COMPLAINANT|OPPOSITE PARTY|APPLICANT|ACCUSED|APPELLANT|PLAINTIFF|DEFENDANT))"
    );
    private static final Pattern AFFIDAVIT_KEYWORDS = Pattern.compile(
            "(?i)(?:\\bAFFIDAVIT\\b|\\bsolemnly affirm\\b|\\bDEPONENT\\b)"
    );
    private static final Pattern VERIFICATION_KEYWORDS = Pattern.compile(
            "(?i)(?:\\bVERIFICATION\\b|\\bVerified at\\b|\\bdo hereby verify\\b)"
    );

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceArgumentSheetRepository argumentSheetRepository;
    private final DocumentBlockRenderer blockRenderer;
    private final WorkspaceStoragePort storagePort;
    private final TransactionOperations transactionOperations;

    @Autowired
    public DocxDraftImportService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            @Autowired(required = false) WorkspaceArgumentSheetRepository argumentSheetRepository,
            @Autowired(required = false) DocumentBlockRenderer blockRenderer,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            @Autowired(required = false) TransactionOperations transactionOperations
    ) {
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.argumentSheetRepository = argumentSheetRepository;
        this.blockRenderer = blockRenderer != null ? blockRenderer : new DocumentBlockRenderer();
        this.storagePort = storagePort;
        this.transactionOperations = transactionOperations;
    }

    public DocxDraftImportService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            DocumentBlockRenderer blockRenderer,
            WorkspaceStoragePort storagePort
    ) {
        this(workspaceRepository, draftRepository, argumentSheetRepository, blockRenderer, storagePort, null);
    }

    public WorkspaceDraft importDocxAsDraft(
            UUID workspaceId,
            String clerkUserId,
            MultipartFile file,
            String optionalTitle,
            CourtFormatProfile optionalProfile
    ) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-empty .docx file is required.");
        }
        if (file.getSize() > MAX_DOCX_UPLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded .docx exceeds the 15 MB limit.");
        }

        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read uploaded .docx bytes.", e);
        }

        return importDocxBytes(workspaceId, clerkUserId, rawBytes, file.getOriginalFilename(), optionalTitle, optionalProfile);
    }

    public WorkspaceDraft importDocxBytes(
            UUID workspaceId,
            String clerkUserId,
            byte[] rawBytes,
            String originalFilename,
            String optionalTitle,
            CourtFormatProfile optionalProfile
    ) {
        validateDocxPayloadSecurity(rawBytes);

        List<DocumentBlock> parsedBlocks = parseDocxBodyElements(rawBytes);
        if (parsedBlocks.isEmpty()) {
            parsedBlocks = List.of(new DocumentBlock(
                    "blk_00", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, null,
                    BlockAlign.JUSTIFY, false, BlockStatus.STATIC, "", "", List.of(), List.of(), Map.of()
            ));
        }

        Map<String, String> filledParticulars = new LinkedHashMap<>();
        DocumentBlockRenderer.RenderedBlocksResult rendered = blockRenderer.resolveAndRenderMarkdown(
                parsedBlocks, filledParticulars, null
        );

        String resolvedTitle = resolveImportTitle(optionalTitle, originalFilename);
        CourtFormatProfile resolvedProfile = optionalProfile != null
                ? optionalProfile
                : detectFormatProfileFromBlocks(rendered.resolvedBlocks());

        UUID newDraftId = UUID.randomUUID();
        String uploadedObjectKey = null;
        if (storagePort != null && storagePort.isConfigured()) {
            // Confirm workspace exists before writing to R2
            workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));
            String safeName = sanitizeFilename(originalFilename);
            String objectKey = "workspaces/" + workspaceId + "/drafts/" + newDraftId + "/" + safeName;
            try {
                storagePort.putObjectBytes(
                        objectKey,
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        rawBytes
                );
                uploadedObjectKey = objectKey;
            } catch (Exception e) {
                log.warn("Failed archiving imported .docx to R2 (continuing with parsed draft): {}", e.getMessage());
            }
        }

        final String finalObjectKey = uploadedObjectKey;
        return executeInTransaction(() -> {
            LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

            Integer latestLedgerVer = workspace.getFactLedger() != null ? workspace.getFactLedger().version() : null;
            Integer latestSheetVer = findLatestSheetVersion(workspaceId, clerkUserId);

            WorkspaceDraft draft = new WorkspaceDraft();
            draft.setDraftId(newDraftId);
            draft.setWorkspaceId(workspaceId);
            draft.setClerkUserId(clerkUserId);
            draft.setTemplateId(null);
            draft.setTitle(resolvedTitle);
            draft.setVersion(1);
            draft.setSourceType(DraftSourceType.IMPORTED_DOCX);
            draft.setCourtFormatProfile(resolvedProfile);
            draft.setPopulationStatus(DraftPopulationStatus.IDLE);
            draft.setSourceFactLedgerVersion(latestLedgerVer);
            draft.setSourceArgumentSheetVersion(latestSheetVer);
            draft.setFilledParticulars(filledParticulars);
            draft.setGeneratedAiBlocks(new LinkedHashMap<>());
            draft.setDocumentBlocks(new ArrayList<>(rendered.resolvedBlocks()));
            draft.setMissingParticularKeys(rendered.missingParticularKeys());
            draft.setRenderedMarkdown(rendered.renderedMarkdown());
            draft.setSourceStorageObjectKey(finalObjectKey);
            draft.setCreatedAt(Instant.now());
            draft.setUpdatedAt(Instant.now());

            log.info("Imported .docx '{}' into workspace '{}' as draft '{}' ({} blocks, profile={})",
                    originalFilename, workspaceId, draft.getDraftId(), rendered.resolvedBlocks().size(), resolvedProfile);
            return draftRepository.save(draft);
        });
    }

    private <T> T executeInTransaction(java.util.function.Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }

    private void validateDocxPayloadSecurity(byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded .docx is empty.");
        }
        if (rawBytes.length > MAX_DOCX_UPLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded .docx exceeds the 15 MB limit.");
        }
        // Reject legacy binary OLE2 .doc magic signature
        if (rawBytes.length >= 8
                && (rawBytes[0] & 0xFF) == 0xD0
                && (rawBytes[1] & 0xFF) == 0xCF
                && (rawBytes[2] & 0xFF) == 0x11
                && (rawBytes[3] & 0xFF) == 0xE0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Legacy .doc format is not supported; please save as .docx");
        }
        // Verify PK\x03\x04 ZIP header
        if (rawBytes.length < 4
                || (rawBytes[0] & 0xFF) != 0x50
                || (rawBytes[1] & 0xFF) != 0x4B
                || (rawBytes[2] & 0xFF) != 0x03
                || (rawBytes[3] & 0xFF) != 0x04) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid .docx file signature; expected OOXML ZIP archive.");
        }

        boolean foundDocumentXml = false;
        int entryCount = 0;
        long totalUncompressed = 0L;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(rawBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Archive exceeds maximum permitted ZIP entries (" + MAX_ZIP_ENTRIES + ").");
                }
                if ("word/document.xml".equalsIgnoreCase(entry.getName())) {
                    foundDocumentXml = true;
                }

                long entryUncompressed = 0L;
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    entryUncompressed += read;
                    totalUncompressed += read;
                    if (totalUncompressed > MAX_UNCOMPRESSED_BYTES) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Archive uncompressed size exceeds 50 MB safety limit.");
                    }
                    long compressedSize = entry.getCompressedSize();
                    if (compressedSize > 0 && ((double) entryUncompressed / (double) compressedSize) > MAX_INFLATE_RATIO) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Archive rejected due to unsafe compression ratio.");
                    }
                }
                zis.closeEntry();
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed .docx ZIP structure: " + e.getMessage(), e);
        }

        if (((double) totalUncompressed / (double) rawBytes.length) > MAX_INFLATE_RATIO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Archive overall inflation ratio exceeds 100:1 safety limit.");
        }
        if (!foundDocumentXml) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded archive is missing word/document.xml.");
        }
    }

    private List<DocumentBlock> parseDocxBodyElements(byte[] rawBytes) {
        List<DocumentBlock> blocks = new ArrayList<>();
        int index = 0;

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(rawBytes))) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String markdownText = extractParagraphMarkdown(paragraph);
                    if (markdownText.isBlank()) {
                        continue;
                    }
                    blocks.add(classifyParagraphBlock(paragraph, markdownText, index++));
                } else if (element instanceof XWPFTable table) {
                    DocumentBlock tableBlock = convertTableToBlock(table, index);
                    if (tableBlock != null) {
                        blocks.add(tableBlock);
                        index++;
                    }
                }
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Failed to parse .docx contents: " + e.getMessage(), e);
        }

        return blocks;
    }

    private DocumentBlock classifyParagraphBlock(XWPFParagraph paragraph, String text, int index) {
        String blockId = String.format("blk_%02d", index);
        BlockAlign align = mapAlignment(paragraph.getAlignment());
        String style = paragraph.getStyle() != null ? paragraph.getStyle() : "";

        if (AFFIDAVIT_KEYWORDS.matcher(text).find()) {
            return new DocumentBlock(blockId, BlockType.AFFIDAVIT, BlockRole.CLOSING, null,
                    "Affidavit", BlockAlign.JUSTIFY, false, BlockStatus.STATIC, text, text, List.of(), List.of(), Map.of());
        }
        if (VERIFICATION_KEYWORDS.matcher(text).find()) {
            return new DocumentBlock(blockId, BlockType.VERIFICATION, BlockRole.CLOSING, null,
                    "Verification", BlockAlign.LEFT, false, BlockStatus.STATIC, text, text, List.of(), List.of(), Map.of());
        }
        if (PARTY_KEYWORDS.matcher(text).find() || align == BlockAlign.RIGHT) {
            return new DocumentBlock(blockId, BlockType.PARTY_BLOCK, BlockRole.PARTIES, null,
                    "Parties", align, false, BlockStatus.STATIC, text, text, List.of(), List.of(), Map.of());
        }
        if (index <= 3 && (align == BlockAlign.CENTER || COURT_HEADER_KEYWORDS.matcher(text).find())) {
            return new DocumentBlock(blockId, BlockType.CAUSE_TITLE, BlockRole.HEADER, null,
                    "Cause Title", BlockAlign.CENTER, false, BlockStatus.STATIC, text, text, List.of(), List.of(), Map.of());
        }
        if (style.toLowerCase(Locale.ROOT).startsWith("heading")) {
            String headingMd = text.startsWith("#") ? text : ("## " + stripBoldWrapper(text));
            return new DocumentBlock(blockId, BlockType.HEADING, BlockRole.BOILERPLATE, null,
                    null, align, false, BlockStatus.STATIC, headingMd, headingMd, List.of(), List.of(), Map.of());
        }

        return new DocumentBlock(blockId, BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null,
                null, align == BlockAlign.LEFT ? BlockAlign.JUSTIFY : align, false, BlockStatus.STATIC,
                text, text, List.of(), List.of(), Map.of());
    }

    private DocumentBlock convertTableToBlock(XWPFTable table, int index) {
        List<XWPFTableRow> tableRows = table.getRows();
        if (tableRows == null || tableRows.isEmpty()) {
            return null;
        }
        List<List<String>> extractedRows = new ArrayList<>(tableRows.size());
        for (XWPFTableRow row : tableRows) {
            List<XWPFTableCell> cells = row.getTableCells();
            List<String> rowCells = new ArrayList<>(cells.size());
            for (XWPFTableCell cell : cells) {
                rowCells.add(cell.getText() != null ? cell.getText().trim() : "");
            }
            extractedRows.add(rowCells);
        }
        List<String> headers = extractedRows.get(0);
        List<List<String>> dataRows = extractedRows.size() > 1 ? extractedRows.subList(1, extractedRows.size()) : List.of();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("headers", headers);
        meta.put("rows", dataRows);

        return new DocumentBlock(
                String.format("blk_%02d", index),
                BlockType.TABLE,
                BlockRole.BOILERPLATE,
                null,
                "Table",
                BlockAlign.LEFT,
                false,
                BlockStatus.STATIC,
                "",
                "",
                List.of(),
                List.of(),
                meta
        );
    }

    private String extractParagraphMarkdown(XWPFParagraph paragraph) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return paragraph.getText() != null ? paragraph.getText().trim() : "";
        }
        StringBuilder sb = new StringBuilder();
        for (XWPFRun run : runs) {
            String runText = run.text();
            if (runText == null || runText.isEmpty()) {
                continue;
            }
            if (runText.isBlank()) {
                sb.append(runText);
                continue;
            }
            String leading = runText.substring(0, runText.indexOf(runText.trim()));
            String core = runText.trim();
            int endIdx = runText.lastIndexOf(core) + core.length();
            String trailing = runText.substring(endIdx);

            sb.append(leading);
            if (run.isBold() && run.isItalic()) {
                sb.append("***").append(core).append("***");
            } else if (run.isBold()) {
                sb.append("**").append(core).append("**");
            } else if (run.isItalic()) {
                sb.append("*").append(core).append("*");
            } else {
                sb.append(core);
            }
            sb.append(trailing);
        }
        return sb.toString().replace("\u00A0", " ").trim();
    }

    private BlockAlign mapAlignment(ParagraphAlignment alignment) {
        if (alignment == null) {
            return BlockAlign.LEFT;
        }
        return switch (alignment) {
            case CENTER -> BlockAlign.CENTER;
            case RIGHT -> BlockAlign.RIGHT;
            case BOTH, DISTRIBUTE -> BlockAlign.JUSTIFY;
            default -> BlockAlign.LEFT;
        };
    }

    private CourtFormatProfile detectFormatProfileFromBlocks(List<DocumentBlock> blocks) {
        StringBuilder preview = new StringBuilder();
        for (int i = 0; i < Math.min(blocks.size(), 6); i++) {
            preview.append(blocks.get(i).resolvedContent()).append(' ');
        }
        String upper = preview.toString().toUpperCase(Locale.ROOT);
        if (upper.contains("SUPREME COURT")) {
            return CourtFormatProfile.SC_A4;
        }
        if (upper.contains("HIGH COURT")) {
            return CourtFormatProfile.HC_A4;
        }
        if (upper.contains("LEGAL NOTICE")) {
            return CourtFormatProfile.LEGAL_NOTICE;
        }
        return CourtFormatProfile.DISTRICT_STANDARD;
    }

    private String resolveImportTitle(String optionalTitle, String originalFilename) {
        if (optionalTitle != null && !optionalTitle.isBlank()) {
            return optionalTitle.trim();
        }
        if (originalFilename != null && !originalFilename.isBlank()) {
            return originalFilename.replaceAll("\\.[dD][oO][cC][xX]$", "").trim();
        }
        return "Imported Legal Draft";
    }

    private String sanitizeFilename(String filename) {
        String base = (filename != null && !filename.isBlank()) ? filename.trim() : "imported_draft.docx";
        base = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        return base.isBlank() ? "imported_draft.docx" : base;
    }

    private String stripBoldWrapper(String text) {
        if (text.startsWith("**") && text.endsWith("**") && text.length() > 4) {
            return text.substring(2, text.length() - 2).trim();
        }
        return text;
    }

    private Integer findLatestSheetVersion(UUID workspaceId, String clerkUserId) {
        if (argumentSheetRepository == null) {
            return null;
        }
        List<WorkspaceArgumentSheet> sheets = argumentSheetRepository
                .findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId);
        return (sheets != null && !sheets.isEmpty()) ? sheets.get(0).getVersion() : null;
    }
}
