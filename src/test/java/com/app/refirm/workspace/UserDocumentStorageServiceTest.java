package com.app.refirm.workspace;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.exception.UploadValidationException;
import com.app.refirm.upload.policy.DefaultUploadPolicy;
import com.app.refirm.upload.policy.UploadPolicy;
import com.app.refirm.upload.repository.UploadSessionRepository;
import com.app.refirm.upload.service.DefaultUniversalUploadService;
import com.app.refirm.upload.service.UniversalUploadService;
import com.app.refirm.upload.validation.BasicFileValidator;
import com.app.refirm.upload.validation.ContentTypeMagicBytesValidator;
import com.app.refirm.upload.validation.DocxFileValidator;
import com.app.refirm.upload.validation.PdfFileValidator;
import com.app.refirm.upload.validation.UploadValidationPipeline;
import com.app.refirm.upload.validation.ValidationErrorCode;
import com.app.refirm.workspace.controller.dto.DocumentDownloadUrlResponse;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class UserDocumentStorageServiceTest {

    private static final long MAX_BYTES = 78_643_200L;
    private static final String BUCKET = "refirmai-user-docs-test";
    private static final String USER_1 = "user_clerk_111";
    private static final String USER_2 = "user_clerk_222";

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private UploadSessionRepository uploadSessionRepository;
    private WorkspaceStoragePort storagePort;
    private WorkspaceAsyncIngestionService asyncIngestionService;
    private UniversalUploadService universalUploadService;
    private UserDocumentStorageService service;
    private Map<UUID, WorkspaceDocument> inMemoryDocs;
    private Map<UUID, UploadSession> inMemorySessions;
    private AtomicInteger saveCount;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        uploadSessionRepository = mock(UploadSessionRepository.class);
        storagePort = mock(WorkspaceStoragePort.class);
        asyncIngestionService = mock(WorkspaceAsyncIngestionService.class);

        inMemoryDocs = new ConcurrentHashMap<>();
        inMemorySessions = new ConcurrentHashMap<>();
        saveCount = new AtomicInteger(0);

        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.bucketName()).thenReturn(BUCKET);
        when(storagePort.generatePresignedPutUrl(anyString(), anyString(), anyLong(), any(Duration.class)))
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedUpload(
                        "https://s3.ap-south-1.amazonaws.com/" + BUCKET + "/" + inv.getArgument(0) + "?X-Amz-Signature=abc",
                        Map.of(
                                "Content-Type", inv.getArgument(1),
                                "Content-Length", String.valueOf((Long) inv.getArgument(2))
                        ),
                        900L
                ));

        when(uploadSessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> {
            UploadSession session = inv.getArgument(0);
            inMemorySessions.put(session.getUploadSessionId(), session);
            return session;
        });
        when(uploadSessionRepository.findByUploadSessionIdAndClerkUserId(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    UploadSession session = inMemorySessions.get(id);
                    return (session != null && userId.equals(session.getClerkUserId()))
                            ? Optional.of(session)
                            : Optional.empty();
                });

        UploadPolicy uploadPolicy = new DefaultUploadPolicy(MAX_BYTES, 900L, 1800L);
        UploadValidationPipeline validationPipeline = new UploadValidationPipeline(List.of(
                new BasicFileValidator(uploadPolicy),
                new ContentTypeMagicBytesValidator(),
                new PdfFileValidator(),
                new DocxFileValidator()
        ));
        universalUploadService = new DefaultUniversalUploadService(
                uploadSessionRepository, storagePort, uploadPolicy, validationPipeline, null
        );

        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            saveCount.incrementAndGet();
            WorkspaceDocument doc = inv.getArgument(0);
            inMemoryDocs.put(doc.getDocumentId(), doc);
            return doc;
        });

        when(documentRepository.findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID docId = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    WorkspaceDocument doc = inMemoryDocs.get(docId);
                    if (doc != null && userId.equals(doc.getClerkUserId()) && doc.getDeletedAt() == null) {
                        return Optional.of(doc);
                    }
                    return Optional.empty();
                });

        when(documentRepository.findByClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(anyString()))
                .thenAnswer(inv -> {
                    String userId = inv.getArgument(0);
                    return inMemoryDocs.values().stream()
                            .filter(d -> userId.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt).reversed())
                            .toList();
                });

        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(
                any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID wsId = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    return inMemoryDocs.values().stream()
                            .filter(d -> wsId.equals(d.getWorkspaceId())
                                    && userId.equals(d.getClerkUserId())
                                    && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt).reversed())
                            .toList();
                });

        when(documentRepository.findById(any(UUID.class)))
                .thenAnswer(inv -> Optional.ofNullable(inMemoryDocs.get(inv.getArgument(0))));

        when(documentRepository.countByStorageObjectKeyAndDeletedAtIsNull(anyString()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    return inMemoryDocs.values().stream()
                            .filter(d -> key.equals(d.getStorageObjectKey()) && d.getDeletedAt() == null)
                            .count();
                });

        when(documentRepository.lockActiveDocumentsByStorageObjectKey(anyString()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    return inMemoryDocs.values().stream()
                            .filter(d -> key.equals(d.getStorageObjectKey()) && d.getDeletedAt() == null)
                            .toList();
                });

        when(documentRepository.findByStorageDeletePendingTrueOrderByDeletedAtAsc())
                .thenAnswer(inv -> inMemoryDocs.values().stream()
                        .filter(WorkspaceDocument::isStorageDeletePending)
                        .sorted(Comparator.comparing(d -> d.getDeletedAt() != null ? d.getDeletedAt() : Instant.EPOCH))
                        .toList());

        service = new UserDocumentStorageService(
                workspaceRepository,
                documentRepository,
                storagePort,
                asyncIngestionService,
                universalUploadService,
                null,
                900L,
                MAX_BYTES
        );
    }

    @Test
    @DisplayName("Initiates independent document upload via staging key while preserving canonical permanent key on document")
    void initiatesIndependentDocumentUpload() {
        InitiateDocumentUploadRequest req = new InitiateDocumentUploadRequest(
                "notes.pdf", "application/pdf", 2048L, null, DocumentType.EVIDENCE_OTHER
        );

        InitiateDocumentUploadResponse resp = service.initiateUpload(USER_1, req);

        assertNotNull(resp.documentId());
        String expectedPermanentKey = "users/" + USER_1 + "/documents/" + resp.documentId() + "/original";
        assertTrue(DocumentStorageKeys.isStagingRawKey(resp.storageKey()));
        assertTrue(resp.storageKey().startsWith("staging/" + USER_1 + "/"));
        assertTrue(resp.uploadUrl().contains(resp.storageKey()));
        assertEquals(900L, resp.expiresInSeconds());
        assertEquals("application/pdf", resp.requiredHeaders().get("Content-Type"));
        assertEquals("2048", resp.requiredHeaders().get("Content-Length"));

        WorkspaceDocument saved = inMemoryDocs.get(resp.documentId());
        assertNotNull(saved);
        assertNotNull(saved.getUploadSessionId());
        assertNull(saved.getWorkspaceId());
        assertEquals(USER_1, saved.getClerkUserId());
        assertEquals("notes.pdf", saved.getFileName());
        assertEquals("application/pdf", saved.getMimeType());
        assertEquals(2048L, saved.getFileSizeBytes());
        assertEquals(BUCKET, saved.getStorageBucket());
        assertEquals(expectedPermanentKey, saved.getStorageObjectKey());
        assertEquals(IngestionStatus.UPLOADING, saved.getIngestionStatus());
        assertFalse(saved.isIncludedInCaseContext());
    }

    @Test
    @DisplayName("Initiates Matter-linked document upload without embedding workspaceId into S3 keys")
    void initiatesMatterLinkedDocumentUpload() {
        UUID workspaceId = UUID.randomUUID();
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(workspaceId);
        ws.setClerkUserId(USER_1);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, USER_1)).thenReturn(Optional.of(ws));

        InitiateDocumentUploadRequest req = new InitiateDocumentUploadRequest(
                "Sharma_vs_ABC.pdf", "application/pdf", 4096L, workspaceId, DocumentType.CONTRACT_AGREEMENT
        );

        InitiateDocumentUploadResponse resp = service.initiateUpload(USER_1, req);

        String expectedPermanentKey = "users/" + USER_1 + "/documents/" + resp.documentId() + "/original";
        assertTrue(DocumentStorageKeys.isStagingRawKey(resp.storageKey()));
        assertFalse(resp.storageKey().contains(workspaceId.toString()));

        WorkspaceDocument saved = inMemoryDocs.get(resp.documentId());
        assertEquals(expectedPermanentKey, saved.getStorageObjectKey());
        assertEquals(workspaceId, saved.getWorkspaceId());
        assertEquals(USER_1, saved.getClerkUserId());
        assertEquals(DocumentType.CONTRACT_AGREEMENT, saved.getDocumentType());
    }

    @Test
    @DisplayName("Rejects initiation when workspace does not exist or belongs to another user")
    void rejectsUnauthorizedWorkspace() {
        UUID foreignWorkspaceId = UUID.randomUUID();
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(foreignWorkspaceId, USER_1))
                .thenReturn(Optional.empty());

        InitiateDocumentUploadRequest req = new InitiateDocumentUploadRequest(
                "contract.pdf", "application/pdf", 1024L, foreignWorkspaceId, null
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.initiateUpload(USER_1, req));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(storagePort, never()).generatePresignedPutUrl(anyString(), anyString(), anyLong(), any());
        assertTrue(inMemoryDocs.isEmpty());
    }

    @Test
    @DisplayName("Validates filename, path traversal, MIME type, and file size across all supported formats")
    void validatesMetadataAndSupportedFormats() {
        // Reject empty filename
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest(" ", "application/pdf", 100L, null, null)));

        // Reject path traversal
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("../../secret.txt", "text/plain", 100L, null, null)));
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("folder/contract.pdf", "application/pdf", 100L, null, null)));
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("folder\\contract.pdf", "application/pdf", 100L, null, null)));

        // Reject invalid MIME or mismatched extension
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("script.exe", "application/octet-stream", 100L, null, null)));
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("contract.pdf", "image/png", 100L, null, null)));

        // Reject invalid file size
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("contract.pdf", "application/pdf", 0L, null, null)));
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("contract.pdf", "application/pdf", -10L, null, null)));
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("contract.pdf", "application/pdf", MAX_BYTES + 1L, null, null)));
        assertBadRequest(() -> service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("contract.pdf", "application/pdf", null, null, null)));

        // Accept Office & image/text formats
        Map<String, String> supported = Map.ofEntries(
                Map.entry("a.pdf", "application/pdf"),
                Map.entry("b.doc", "application/msword"),
                Map.entry("c.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
                Map.entry("d.xls", "application/vnd.ms-excel"),
                Map.entry("e.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                Map.entry("f.ppt", "application/vnd.ms-powerpoint"),
                Map.entry("g.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
                Map.entry("h.png", "image/png"),
                Map.entry("i.jpg", "image/jpeg"),
                Map.entry("j.jpeg", "image/jpeg"),
                Map.entry("k.webp", "image/webp"),
                Map.entry("l.txt", "text/plain; charset=utf-8")
        );
        for (Map.Entry<String, String> entry : supported.entrySet()) {
            InitiateDocumentUploadResponse resp = service.initiateUpload(USER_1,
                    new InitiateDocumentUploadRequest(entry.getKey(), entry.getValue(), 512L, null, null));
            assertNotNull(resp.documentId());
        }
    }

    @Test
    @DisplayName("Confirms Matter PDF via UniversalUploadService (staging -> validate -> CopyObject -> permanent), sets PENDING, and is idempotent")
    void confirmsMatterPdfIdempotently() throws Exception {
        UUID workspaceId = UUID.randomUUID();
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(workspaceId);
        ws.setClerkUserId(USER_1);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, USER_1)).thenReturn(Optional.of(ws));

        byte[] pdfBytes = createValidPdfBytes();
        InitiateDocumentUploadResponse init = service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("bail.pdf", "application/pdf", (long) pdfBytes.length, workspaceId, null));

        String permanentKey = "users/" + USER_1 + "/documents/" + init.documentId() + "/original";
        when(storagePort.headObject(init.storageKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"etag-1\""));
        when(storagePort.downloadBytes(init.storageKey())).thenReturn(pdfBytes);

        UserDocumentResponse first = service.confirmUpload(USER_1, init.documentId());
        assertEquals(IngestionStatus.PENDING, first.ingestionStatus());
        verify(storagePort).copyObject(init.storageKey(), permanentKey);
        verify(storagePort).deleteObject(init.storageKey());
        verify(asyncIngestionService, times(1)).enqueueConfirmedDocument(workspaceId, init.documentId(), USER_1);

        int docsBeforeRepeat = inMemoryDocs.size();
        int savesBeforeRepeat = saveCount.get();

        // Repeated confirmation must not create duplicates, re-copy, or re-enqueue ingestion
        UserDocumentResponse second = service.confirmUpload(USER_1, init.documentId());
        UserDocumentResponse third = service.confirmUpload(USER_1, init.documentId());
        assertEquals(IngestionStatus.PENDING, second.ingestionStatus());
        assertEquals(IngestionStatus.PENDING, third.ingestionStatus());
        assertEquals(docsBeforeRepeat, inMemoryDocs.size());
        assertEquals(savesBeforeRepeat, saveCount.get());
        verify(storagePort, times(1)).copyObject(init.storageKey(), permanentKey);
        verify(asyncIngestionService, times(1)).enqueueConfirmedDocument(workspaceId, init.documentId(), USER_1);
    }

    @Test
    @DisplayName("Confirms Office files and independent documents to READY without triggering unsupported OCR")
    void confirmsOfficeAndIndependentDocumentsToReady() throws Exception {
        UUID workspaceId = UUID.randomUUID();
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(workspaceId);
        ws.setClerkUserId(USER_1);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, USER_1)).thenReturn(Optional.of(ws));

        byte[] docxBytes = createValidDocxBytes();
        String docxMime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        InitiateDocumentUploadResponse officeInit = service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest(
                        "draft.docx",
                        docxMime,
                        (long) docxBytes.length,
                        workspaceId,
                        null
                ));
        when(storagePort.headObject(officeInit.storageKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(docxBytes.length, docxMime, "\"etag-docx\""));
        when(storagePort.downloadBytes(officeInit.storageKey())).thenReturn(docxBytes);

        UserDocumentResponse officeResp = service.confirmUpload(USER_1, officeInit.documentId());
        assertEquals(IngestionStatus.READY, officeResp.ingestionStatus());

        byte[] pdfBytes = createValidPdfBytes();
        InitiateDocumentUploadResponse indieInit = service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("profile.pdf", "application/pdf", (long) pdfBytes.length, null, null));
        when(storagePort.headObject(indieInit.storageKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"etag-pdf\""));
        when(storagePort.downloadBytes(indieInit.storageKey())).thenReturn(pdfBytes);

        UserDocumentResponse indieResp = service.confirmUpload(USER_1, indieInit.documentId());
        assertEquals(IngestionStatus.READY, indieResp.ingestionStatus());
        assertNull(indieResp.workspaceId());

        verify(asyncIngestionService, never()).enqueueConfirmedDocument(any(), any(), anyString());
    }

    @Test
    @DisplayName("Rejects confirmation when S3 object is missing, size mismatches, PDF is invalid/encrypted, or document belongs to another user")
    void enforcesOwnershipAndS3VerificationOnConfirm() throws Exception {
        InitiateDocumentUploadResponse init = service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("evidence.pdf", "application/pdf", 2048L, null, null));

        // Another user cannot confirm USER_1's document
        ResponseStatusException foreignEx = assertThrows(ResponseStatusException.class,
                () -> service.confirmUpload(USER_2, init.documentId()));
        assertEquals(HttpStatus.NOT_FOUND, foreignEx.getStatusCode());
        verify(storagePort, never()).headObject(anyString());

        // Missing S3 object rejected
        when(storagePort.headObject(init.storageKey()))
                .thenThrow(new StorageObjectNotFoundException("Missing"));
        assertThrows(StorageObjectNotFoundException.class,
                () -> service.confirmUpload(USER_1, init.documentId()));
        assertEquals(IngestionStatus.UPLOADING, inMemoryDocs.get(init.documentId()).getIngestionStatus());
        verify(storagePort, never()).copyObject(anyString(), anyString());

        // Size mismatch rejected and staging deleted
        doReturn(new WorkspaceStoragePort.StoredObjectHead(9999L, "application/pdf", "\"e-size\""))
                .when(storagePort).headObject(init.storageKey());
        UploadValidationException sizeEx = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(USER_1, init.documentId()));
        assertEquals(ValidationErrorCode.SIZE_MISMATCH, sizeEx.getErrorCode());
        assertEquals(IngestionStatus.UPLOADING, inMemoryDocs.get(init.documentId()).getIngestionStatus());
        verify(storagePort, never()).copyObject(anyString(), anyString());

        // Password-protected PDF rejected before promotion
        byte[] encryptedPdf = createEncryptedPdfBytes("secret");
        InitiateDocumentUploadResponse encInit = service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("locked.pdf", "application/pdf", (long) encryptedPdf.length, null, null));
        when(storagePort.headObject(encInit.storageKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(encryptedPdf.length, "application/pdf", "\"e-enc\""));
        when(storagePort.downloadBytes(encInit.storageKey())).thenReturn(encryptedPdf);
        UploadValidationException encEx = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(USER_1, encInit.documentId()));
        assertEquals(ValidationErrorCode.PASSWORD_PROTECTED_FILE, encEx.getErrorCode());
        verify(storagePort, never()).copyObject(eq(encInit.storageKey()), anyString());

        // Storage SDK exception maps cleanly to 503 without leaking raw SDK details
        InitiateDocumentUploadResponse errInit = service.initiateUpload(USER_1,
                new InitiateDocumentUploadRequest("timeout.pdf", "application/pdf", 2048L, null, null));
        when(storagePort.headObject(errInit.storageKey())).thenThrow(new DocumentStorageException("S3 timeout"));
        ResponseStatusException storageEx = assertThrows(ResponseStatusException.class,
                () -> service.confirmUpload(USER_1, errInit.documentId()));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, storageEx.getStatusCode());
    }

    @Test
    @DisplayName("Lists active independent and Matter documents newest-first, excludes other users and soft-deleted docs, and filters by authorized workspace")
    void listsActiveDocumentsWithOwnershipAndWorkspaceFilter() {
        UUID ws1 = UUID.randomUUID();
        UUID ws2 = UUID.randomUUID();
        LegalWorkspace workspace1 = new LegalWorkspace();
        workspace1.setWorkspaceId(ws1);
        workspace1.setClerkUserId(USER_1);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(ws1, USER_1)).thenReturn(Optional.of(workspace1));
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(ws2, USER_1)).thenReturn(Optional.empty());

        Instant t0 = Instant.parse("2026-12-01T10:00:00Z");

        WorkspaceDocument indieOld = buildStoredDoc(USER_1, null, "notes.pdf", IngestionStatus.READY, t0, null);
        WorkspaceDocument matterMid = buildStoredDoc(USER_1, ws1, "contract.pdf", IngestionStatus.READY, t0.plusSeconds(60), null);
        WorkspaceDocument indieNewest = buildStoredDoc(USER_1, null, "brief.docx", IngestionStatus.PENDING, t0.plusSeconds(120), null);
        WorkspaceDocument softDeleted = buildStoredDoc(USER_1, ws1, "old_deleted.pdf", IngestionStatus.DELETED, t0.plusSeconds(180), t0.plusSeconds(200));
        WorkspaceDocument otherUserDoc = buildStoredDoc(USER_2, null, "foreign.pdf", IngestionStatus.READY, t0.plusSeconds(240), null);

        inMemoryDocs.put(indieOld.getDocumentId(), indieOld);
        inMemoryDocs.put(matterMid.getDocumentId(), matterMid);
        inMemoryDocs.put(indieNewest.getDocumentId(), indieNewest);
        inMemoryDocs.put(softDeleted.getDocumentId(), softDeleted);
        inMemoryDocs.put(otherUserDoc.getDocumentId(), otherUserDoc);

        // User-wide listing: includes independent + Matter docs, excludes soft-deleted and other user's docs, newest first
        List<UserDocumentResponse> allUserDocs = service.listDocuments(USER_1, null);
        assertEquals(3, allUserDocs.size());
        assertEquals(indieNewest.getDocumentId(), allUserDocs.get(0).documentId());
        assertEquals(matterMid.getDocumentId(), allUserDocs.get(1).documentId());
        assertEquals(indieOld.getDocumentId(), allUserDocs.get(2).documentId());
        assertNull(allUserDocs.get(0).workspaceId());
        assertEquals(ws1, allUserDocs.get(1).workspaceId());

        // Workspace-filtered listing: returns only active docs in ws1
        List<UserDocumentResponse> ws1Docs = service.listDocuments(USER_1, ws1);
        assertEquals(1, ws1Docs.size());
        assertEquals(matterMid.getDocumentId(), ws1Docs.get(0).documentId());

        // Unauthorized / missing workspace rejected
        ResponseStatusException wsEx = assertThrows(ResponseStatusException.class,
                () -> service.listDocuments(USER_1, ws2));
        assertEquals(HttpStatus.NOT_FOUND, wsEx.getStatusCode());
    }

    @Test
    @DisplayName("Generates presigned GET download URL with original filename and configured expiry, enforcing ownership, soft-delete, and S3 existence")
    void generatesDownloadUrlWithSecurityAndS3Verification() {
        UUID ws1 = UUID.randomUUID();
        LegalWorkspace workspace1 = new LegalWorkspace();
        workspace1.setWorkspaceId(ws1);
        workspace1.setClerkUserId(USER_1);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(ws1, USER_1)).thenReturn(Optional.of(workspace1));

        WorkspaceDocument doc = buildStoredDoc(
                USER_1, ws1, "Sharma_vs_ABC.pdf", IngestionStatus.PENDING, Instant.now(), null
        );
        WorkspaceDocument deletedDoc = buildStoredDoc(
                USER_1, null, "deleted.pdf", IngestionStatus.DELETED, Instant.now(), Instant.now()
        );
        inMemoryDocs.put(doc.getDocumentId(), doc);
        inMemoryDocs.put(deletedDoc.getDocumentId(), deletedDoc);

        String expectedKey = doc.getStorageObjectKey();
        when(storagePort.exists(expectedKey)).thenReturn(true);
        when(storagePort.generatePresignedGetUrl(expectedKey, "Sharma_vs_ABC.pdf", "application/pdf", Duration.ofSeconds(900)))
                .thenReturn(new WorkspaceStoragePort.PresignedDownload(
                        "https://s3.ap-south-1.amazonaws.com/" + BUCKET + "/" + expectedKey + "?X-Amz-Signature=get123",
                        900L
                ));

        // Owner can download (even while PENDING) using exact key, original filename, and configured expiry
        DocumentDownloadUrlResponse download = service.getDownloadUrl(USER_1, doc.getDocumentId());
        assertEquals(doc.getDocumentId(), download.documentId());
        assertEquals("Sharma_vs_ABC.pdf", download.fileName());
        assertEquals(900L, download.expiresInSeconds());
        assertTrue(download.downloadUrl().contains(expectedKey));
        verify(storagePort).generatePresignedGetUrl(
                expectedKey, "Sharma_vs_ABC.pdf", "application/pdf", Duration.ofSeconds(900)
        );

        // Another user cannot download
        ResponseStatusException foreignEx = assertThrows(ResponseStatusException.class,
                () -> service.getDownloadUrl(USER_2, doc.getDocumentId()));
        assertEquals(HttpStatus.NOT_FOUND, foreignEx.getStatusCode());

        // Soft-deleted document cannot be downloaded
        ResponseStatusException deletedEx = assertThrows(ResponseStatusException.class,
                () -> service.getDownloadUrl(USER_1, deletedDoc.getDocumentId()));
        assertEquals(HttpStatus.NOT_FOUND, deletedEx.getStatusCode());

        // Missing S3 object throws StorageObjectNotFoundException cleanly
        when(storagePort.exists(expectedKey)).thenReturn(false);
        assertThrows(StorageObjectNotFoundException.class,
                () -> service.getDownloadUrl(USER_1, doc.getDocumentId()));
    }

    @Test
    @DisplayName("Soft-deletes independent and Matter-linked documents, enforces ownership/workspace access, and excludes deleted docs from listing and download")
    void softDeletesIndependentAndMatterDocumentsSafely() {
        UUID wsId = UUID.randomUUID();
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(USER_1);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(wsId, USER_1)).thenReturn(Optional.of(ws));

        WorkspaceDocument indieDoc = buildStoredDoc(USER_1, null, "notes.pdf", IngestionStatus.READY, Instant.now(), null);
        WorkspaceDocument matterDoc = buildStoredDoc(USER_1, wsId, "petition.pdf", IngestionStatus.READY, Instant.now(), null);
        WorkspaceDocument user2Doc = buildStoredDoc(USER_2, null, "secret.pdf", IngestionStatus.READY, Instant.now(), null);
        inMemoryDocs.put(indieDoc.getDocumentId(), indieDoc);
        inMemoryDocs.put(matterDoc.getDocumentId(), matterDoc);
        inMemoryDocs.put(user2Doc.getDocumentId(), user2Doc);

        // Unauthorized user cannot delete USER_1's document
        ResponseStatusException foreignDel = assertThrows(ResponseStatusException.class,
                () -> service.deleteDocument(USER_2, indieDoc.getDocumentId()));
        assertEquals(HttpStatus.NOT_FOUND, foreignDel.getStatusCode());
        verify(storagePort, never()).deleteObject(indieDoc.getStorageObjectKey());

        // Delete independent document
        service.deleteDocument(USER_1, indieDoc.getDocumentId());
        WorkspaceDocument deletedIndie = inMemoryDocs.get(indieDoc.getDocumentId());
        assertNotNull(deletedIndie);
        assertNotNull(deletedIndie.getDeletedAt());
        assertEquals(IngestionStatus.DELETED, deletedIndie.getIngestionStatus());
        assertFalse(deletedIndie.isIncludedInCaseContext());
        assertFalse(deletedIndie.isStorageDeletePending());
        verify(storagePort, times(1)).deleteObject(indieDoc.getStorageObjectKey());

        // Delete Matter-linked document (does not delete workspace)
        service.deleteDocument(USER_1, matterDoc.getDocumentId());
        WorkspaceDocument deletedMatter = inMemoryDocs.get(matterDoc.getDocumentId());
        assertNotNull(deletedMatter.getDeletedAt());
        assertEquals(IngestionStatus.DELETED, deletedMatter.getIngestionStatus());
        assertFalse(deletedMatter.isStorageDeletePending());
        verify(storagePort, times(1)).deleteObject(matterDoc.getStorageObjectKey());
        verify(workspaceRepository, never()).delete(any());

        // Repeat delete on already-deleted document returns 404
        ResponseStatusException repeatDel = assertThrows(ResponseStatusException.class,
                () -> service.deleteDocument(USER_1, indieDoc.getDocumentId()));
        assertEquals(HttpStatus.NOT_FOUND, repeatDel.getStatusCode());

        // Deleted docs do not appear in listing, cannot download, and USER_2 doc was untouched
        assertTrue(service.listDocuments(USER_1, null).isEmpty());
        assertEquals(1, service.listDocuments(USER_2, null).size());
        assertThrows(ResponseStatusException.class, () -> service.getDownloadUrl(USER_1, indieDoc.getDocumentId()));
        assertTrue(documentRepository.findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(indieDoc.getDocumentId(), USER_1).isEmpty());

        // Unauthorized workspace access on delete is rejected
        UUID foreignWs = UUID.randomUUID();
        WorkspaceDocument orphanedWsDoc = buildStoredDoc(USER_1, foreignWs, "orphan.pdf", IngestionStatus.READY, Instant.now(), null);
        inMemoryDocs.put(orphanedWsDoc.getDocumentId(), orphanedWsDoc);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(foreignWs, USER_1)).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.deleteDocument(USER_1, orphanedWsDoc.getDocumentId()));
        assertNull(inMemoryDocs.get(orphanedWsDoc.getDocumentId()).getDeletedAt());
    }

    @Test
    @DisplayName("Preserves shared S3 object until the final active reference is deleted, and handles missing/failing S3 deletes safely")
    void handlesSharedStorageKeysMissingObjectsAndRetryPendingCleanup() {
        String sharedKey = "users/" + USER_1 + "/documents/" + UUID.randomUUID() + "/original";
        WorkspaceDocument docA = buildStoredDoc(USER_1, null, "copy1.pdf", IngestionStatus.READY, Instant.now(), null);
        docA.setStorageObjectKey(sharedKey);
        WorkspaceDocument docB = buildStoredDoc(USER_1, null, "copy2.pdf", IngestionStatus.READY, Instant.now(), null);
        docB.setStorageObjectKey(sharedKey);
        inMemoryDocs.put(docA.getDocumentId(), docA);
        inMemoryDocs.put(docB.getDocumentId(), docB);

        // Deleting docA preserves shared S3 object because docB is still active
        service.deleteDocument(USER_1, docA.getDocumentId());
        assertEquals(IngestionStatus.DELETED, docA.getIngestionStatus());
        assertFalse(docA.isStorageDeletePending());
        verify(storagePort, never()).deleteObject(sharedKey);
        assertEquals(1, service.listDocuments(USER_1, null).size());

        // Deleting docB triggers S3 delete; simulate temporary S3 failure -> storage_delete_pending stays true
        doThrow(new DocumentStorageException("S3 temporary 503"))
                .doNothing()
                .when(storagePort).deleteObject(sharedKey);

        service.deleteDocument(USER_1, docB.getDocumentId());
        assertNotNull(docB.getDeletedAt());
        assertEquals(IngestionStatus.DELETED, docB.getIngestionStatus());
        assertTrue(docB.isStorageDeletePending());
        assertTrue(service.listDocuments(USER_1, null).isEmpty());

        // Retry resolves pending cleanup once S3 recovers
        int resolved = service.retryPendingStorageDeletions();
        assertEquals(1, resolved);
        assertFalse(docB.isStorageDeletePending());
        verify(storagePort, times(2)).deleteObject(sharedKey);

        // Missing S3 object on delete clears storage_delete_pending cleanly
        WorkspaceDocument missingObjDoc = buildStoredDoc(USER_1, null, "gone.pdf", IngestionStatus.READY, Instant.now(), null);
        inMemoryDocs.put(missingObjDoc.getDocumentId(), missingObjDoc);
        doThrow(new StorageObjectNotFoundException("Not found")).when(storagePort).deleteObject(missingObjDoc.getStorageObjectKey());

        service.deleteDocument(USER_1, missingObjDoc.getDocumentId());
        assertEquals(IngestionStatus.DELETED, missingObjDoc.getIngestionStatus());
        assertFalse(missingObjDoc.isStorageDeletePending());
    }

    private WorkspaceDocument buildStoredDoc(
            String clerkUserId,
            UUID workspaceId,
            String fileName,
            IngestionStatus status,
            Instant createdAt,
            Instant deletedAt
    ) {
        UUID docId = UUID.randomUUID();
        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setDocumentId(docId);
        doc.setClerkUserId(clerkUserId);
        doc.setWorkspaceId(workspaceId);
        doc.setFileName(fileName);
        doc.setMimeType("application/pdf");
        doc.setFileSizeBytes(2048L);
        doc.setDocumentType(DocumentType.EVIDENCE_OTHER);
        doc.setStorageBucket(BUCKET);
        doc.setStorageObjectKey("users/" + clerkUserId + "/documents/" + docId + "/original");
        doc.setIngestionStatus(status);
        doc.setIncludedInCaseContext(false);
        doc.setCreatedAt(createdAt);
        doc.setUpdatedAt(createdAt);
        doc.setDeletedAt(deletedAt);
        return doc;
    }

    private void assertBadRequest(Runnable action) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    private static byte[] createValidPdfBytes() throws Exception {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] createEncryptedPdfBytes(String password) throws Exception {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy(password, password, new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] createValidDocxBytes() throws Exception {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }
}
