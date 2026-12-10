package com.app.refirm.workspace;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.exception.UploadSessionNotFoundException;
import com.app.refirm.upload.exception.UploadValidationException;
import com.app.refirm.upload.model.UploadSessionStatus;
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
import com.app.refirm.workspace.controller.WorkspaceController;
import com.app.refirm.workspace.controller.dto.CreateUploadUrlRequest;
import com.app.refirm.workspace.controller.dto.PresignedUploadUrlResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WorkspaceDocumentUniversalUploadTest {

    private static final long MAX_BYTES = 10L * 1024L * 1024L;
    private static final String USER_A = "user_clerk_A";
    private static final String USER_B = "user_clerk_B";

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private UploadSessionRepository sessionRepository;
    private WorkspaceStoragePort storagePort;
    private ExecutorService ingestionExecutor;
    private UniversalUploadService universalUploadService;
    private WorkspaceAsyncIngestionService asyncIngestionService;

    private Map<UUID, LegalWorkspace> workspaces;
    private Map<UUID, WorkspaceDocument> documents;
    private Map<UUID, UploadSession> sessions;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        sessionRepository = mock(UploadSessionRepository.class);
        storagePort = mock(WorkspaceStoragePort.class);
        ingestionExecutor = mock(ExecutorService.class);

        workspaces = new ConcurrentHashMap<>();
        documents = new ConcurrentHashMap<>();
        sessions = new ConcurrentHashMap<>();

        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.generatePresignedPutUrl(anyString(), anyString(), anyLong(), any(Duration.class)))
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedUpload(
                        "https://s3.example.com/" + inv.getArgument(0),
                        Map.of(
                                "Content-Type", inv.getArgument(1),
                                "Content-Length", String.valueOf((Long) inv.getArgument(2))
                        ),
                        900L
                ));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID wsId = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    LegalWorkspace ws = workspaces.get(wsId);
                    return (ws != null && userId.equals(ws.getClerkUserId())) ? Optional.of(ws) : Optional.empty();
                });

        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument doc = inv.getArgument(0);
            documents.put(doc.getDocumentId(), doc);
            return doc;
        });
        when(documentRepository.findByDocumentIdAndWorkspaceIdAndClerkUserId(any(UUID.class), any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID docId = inv.getArgument(0);
                    UUID wsId = inv.getArgument(1);
                    String userId = inv.getArgument(2);
                    WorkspaceDocument doc = documents.get(docId);
                    return (doc != null && wsId.equals(doc.getWorkspaceId()) && userId.equals(doc.getClerkUserId()))
                            ? Optional.of(doc)
                            : Optional.empty();
                });

        when(sessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> {
            UploadSession s = inv.getArgument(0);
            sessions.put(s.getUploadSessionId(), s);
            return s;
        });
        when(sessionRepository.findByUploadSessionIdAndClerkUserId(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    UploadSession s = sessions.get(id);
                    return (s != null && userId.equals(s.getClerkUserId())) ? Optional.of(s) : Optional.empty();
                });

        UploadPolicy policy = new DefaultUploadPolicy(MAX_BYTES, 900L, 1800L);
        UploadValidationPipeline pipeline = new UploadValidationPipeline(List.of(
                new BasicFileValidator(policy),
                new ContentTypeMagicBytesValidator(),
                new PdfFileValidator(),
                new DocxFileValidator()
        ));
        universalUploadService = new DefaultUniversalUploadService(
                sessionRepository, storagePort, policy, pipeline, null
        );

        asyncIngestionService = new WorkspaceAsyncIngestionService(
                workspaceRepository, documentRepository, null, new FactReconcilerService(),
                null, null, null, null, null,
                storagePort, null, null, 900L, ingestionExecutor, false, null, universalUploadService
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Tests 1, 2, 8: Initiation stages upload, confirmation validates & promotes via CopyObject, and repeat confirm is idempotent")
    void initiateConfirmAndIdempotency() throws Exception {
        UUID wsId = createWorkspace(USER_A);
        byte[] pdfBytes = createValidPdfBytes();

        PresignedUploadUrlResponse init = asyncIngestionService.createPresignedUpload(
                wsId, USER_A, new CreateUploadUrlRequest("plaint.pdf", "application/pdf", (long) pdfBytes.length, DocumentType.EVIDENCE_OTHER)
        );

        assertTrue(DocumentStorageKeys.isStagingRawKey(init.storageObjectKey()));
        assertTrue(init.uploadUrl().contains(init.storageObjectKey()));
        assertEquals(String.valueOf(pdfBytes.length), init.requiredHeaders().get("Content-Length"));

        WorkspaceDocument savedDoc = documents.get(init.documentId());
        assertNotNull(savedDoc);
        assertNotNull(savedDoc.getUploadSessionId());
        String expectedPermanentKey = "workspaces/" + wsId + "/" + init.documentId() + "/plaint.pdf";
        assertEquals(expectedPermanentKey, savedDoc.getStorageObjectKey());
        assertEquals(IngestionStatus.UPLOADING, savedDoc.getIngestionStatus());

        when(storagePort.headObject(init.storageObjectKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"etag-ws-1\""));
        when(storagePort.downloadBytes(init.storageObjectKey())).thenReturn(pdfBytes);

        WorkspaceDocumentDTO firstConfirm = asyncIngestionService.confirmUploadAndQueue(wsId, init.documentId(), USER_A);
        assertEquals(IngestionStatus.PENDING, firstConfirm.ingestionStatus());
        verify(storagePort, times(1)).copyObject(init.storageObjectKey(), expectedPermanentKey);
        verify(storagePort, times(1)).deleteObject(init.storageObjectKey());
        verify(ingestionExecutor, times(1)).submit(any(Runnable.class));
        assertEquals(UploadSessionStatus.PROMOTED, sessions.get(savedDoc.getUploadSessionId()).getStatus());

        // Idempotent retry does not re-copy or re-enqueue processing
        WorkspaceDocumentDTO secondConfirm = asyncIngestionService.confirmUploadAndQueue(wsId, init.documentId(), USER_A);
        assertEquals(IngestionStatus.PENDING, secondConfirm.ingestionStatus());
        verify(storagePort, times(1)).copyObject(init.storageObjectKey(), expectedPermanentKey);
        verify(ingestionExecutor, times(1)).submit(any(Runnable.class));
    }

    @Test
    @DisplayName("Tests 3 & 4: Rejects invalid/dangerous staging file and missing staging object without touching permanent S3")
    void rejectsInvalidAndMissingStagingObjects() {
        UUID wsId = createWorkspace(USER_A);

        // Disguised EXE as .pdf
        byte[] exeBytes = "MZ\u0090\u0000evil-payload".getBytes(StandardCharsets.ISO_8859_1);
        PresignedUploadUrlResponse badInit = asyncIngestionService.createPresignedUpload(
                wsId, USER_A, new CreateUploadUrlRequest("evil.pdf", "application/pdf", (long) exeBytes.length, null)
        );
        when(storagePort.headObject(badInit.storageObjectKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(exeBytes.length, "application/pdf", "\"e-bad\""));
        when(storagePort.downloadBytes(badInit.storageObjectKey())).thenReturn(exeBytes);

        UploadValidationException valEx = assertThrows(UploadValidationException.class,
                () -> asyncIngestionService.confirmUploadAndQueue(wsId, badInit.documentId(), USER_A));
        assertEquals(ValidationErrorCode.INVALID_FILE_SIGNATURE, valEx.getErrorCode());
        verify(storagePort, never()).copyObject(eq(badInit.storageObjectKey()), anyString());
        verify(storagePort).deleteObject(badInit.storageObjectKey());
        assertEquals(UploadSessionStatus.REJECTED,
                sessions.get(documents.get(badInit.documentId()).getUploadSessionId()).getStatus());
        verify(ingestionExecutor, never()).submit(any(Runnable.class));

        // Missing staging object
        PresignedUploadUrlResponse missingInit = asyncIngestionService.createPresignedUpload(
                wsId, USER_A, new CreateUploadUrlRequest("missing.pdf", "application/pdf", 256L, null)
        );
        when(storagePort.headObject(missingInit.storageObjectKey()))
                .thenThrow(new StorageObjectNotFoundException("Missing"));
        assertThrows(StorageObjectNotFoundException.class,
                () -> asyncIngestionService.confirmUploadAndQueue(wsId, missingInit.documentId(), USER_A));
        verify(storagePort, never()).copyObject(eq(missingInit.storageObjectKey()), anyString());
    }

    @Test
    @DisplayName("Tests 5, 6, 10: Enforces workspace ownership, cross-user isolation, and uploadSession mismatch")
    void enforcesOwnershipAndSessionIsolation() {
        UUID wsA = createWorkspace(USER_A);
        UUID wsB = createWorkspace(USER_B);

        // Wrong workspace: USER_B cannot initiate in USER_A's workspace
        ResponseStatusException wrongWs = assertThrows(ResponseStatusException.class,
                () -> asyncIngestionService.createPresignedUpload(
                        wsA, USER_B, new CreateUploadUrlRequest("doc.pdf", "application/pdf", 128L, null)));
        assertEquals(HttpStatus.NOT_FOUND, wrongWs.getStatusCode());
        assertTrue(sessions.isEmpty());

        PresignedUploadUrlResponse initA = asyncIngestionService.createPresignedUpload(
                wsA, USER_A, new CreateUploadUrlRequest("doc.pdf", "application/pdf", 128L, null)
        );

        // Cross-user confirmation rejected
        ResponseStatusException crossUser = assertThrows(ResponseStatusException.class,
                () -> asyncIngestionService.confirmUploadAndQueue(wsA, initA.documentId(), USER_B));
        assertEquals(HttpStatus.NOT_FOUND, crossUser.getStatusCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());

        // Cross-workspace confirmation rejected
        ResponseStatusException crossWs = assertThrows(ResponseStatusException.class,
                () -> asyncIngestionService.confirmUploadAndQueue(wsB, initA.documentId(), USER_A));
        assertEquals(HttpStatus.NOT_FOUND, crossWs.getStatusCode());

        // UploadSession mismatch (session belongs to another user) rejected without CopyObject
        WorkspaceDocument docA = documents.get(initA.documentId());
        UUID foreignSessionId = UUID.randomUUID();
        UploadSession foreignSession = new UploadSession();
        foreignSession.setUploadSessionId(foreignSessionId);
        foreignSession.setClerkUserId(USER_B);
        sessions.put(foreignSessionId, foreignSession);
        docA.setUploadSessionId(foreignSessionId);

        assertThrows(UploadSessionNotFoundException.class,
                () -> asyncIngestionService.confirmUploadAndQueue(wsA, initA.documentId(), USER_A));
        verify(storagePort, never()).copyObject(anyString(), anyString());
    }

    @Test
    @DisplayName("Test 7: WorkspaceController upload endpoints require authenticated principal and reject unauthenticated calls")
    void controllerEnforcesAuthenticatedPrincipal() {
        WorkspaceOrchestratorService orchestrator = mock(WorkspaceOrchestratorService.class);
        WorkspaceController controller = new WorkspaceController(
                orchestrator, null, null, null, null, null, null, null, asyncIngestionService
        );
        UUID wsA = createWorkspace(USER_A);

        // Unauthenticated request must fail with 401 (no fallback to test_user_dev)
        SecurityContextHolder.clearContext();
        ResponseStatusException unauth = assertThrows(ResponseStatusException.class,
                () -> controller.createUploadUrl(wsA, new CreateUploadUrlRequest("a.pdf", "application/pdf", 100L, null)));
        assertEquals(HttpStatus.UNAUTHORIZED, unauth.getStatusCode());

        // Authenticated USER_A succeeds using SecurityContext principal
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_A, "n/a", List.of())
        );
        PresignedUploadUrlResponse resp = controller.createUploadUrl(
                wsA, new CreateUploadUrlRequest("a.pdf", "application/pdf", 100L, null)
        ).getBody();
        assertNotNull(resp);
        assertEquals(USER_A, documents.get(resp.documentId()).getClerkUserId());
    }

    @Test
    @DisplayName("Test 9: Legacy WorkspaceDocument without uploadSessionId remains confirmable via existing permanent key")
    void legacyWorkspaceDocumentRemainsCompatible() {
        UUID wsId = createWorkspace(USER_A);
        UUID docId = UUID.randomUUID();
        String legacyKey = "workspaces/" + wsId + "/" + docId + "/legacy.pdf";

        WorkspaceDocument legacyDoc = new WorkspaceDocument();
        legacyDoc.setDocumentId(docId);
        legacyDoc.setWorkspaceId(wsId);
        legacyDoc.setClerkUserId(USER_A);
        legacyDoc.setFileName("legacy.pdf");
        legacyDoc.setStorageObjectKey(legacyKey);
        legacyDoc.setIngestionStatus(IngestionStatus.UPLOADING);
        legacyDoc.setUploadSessionId(null);
        documents.put(docId, legacyDoc);

        when(storagePort.headObject(legacyKey))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(512L, "application/pdf", "\"e-leg\""));

        WorkspaceDocumentDTO confirmed = asyncIngestionService.confirmUploadAndQueue(wsId, docId, USER_A);
        assertEquals(IngestionStatus.PENDING, confirmed.ingestionStatus());
        verify(ingestionExecutor, times(1)).submit(any(Runnable.class));
    }

    private UUID createWorkspace(String userId) {
        UUID wsId = UUID.randomUUID();
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setFactLedger(CaseFactLedger.empty());
        workspaces.put(wsId, ws);
        return wsId;
    }

    private static byte[] createValidPdfBytes() throws Exception {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }
}
