package com.app.refirm.workspace;

import com.app.refirm.upload.entity.UploadSession;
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
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentContentDeduplicationService;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DocumentContentDeduplicationTest {

    private static final long MAX_BYTES = 10L * 1024L * 1024L;
    private static final String BUCKET = "refirmai-user-docs-test";
    private static final String USER_A = "user_clerk_A";
    private static final String USER_B = "user_clerk_B";

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private UploadSessionRepository sessionRepository;
    private WorkspaceStoragePort storagePort;
    private UserDocumentStorageService userDocService;

    private Map<UUID, WorkspaceDocument> docs;
    private Map<UUID, UploadSession> sessions;
    private Map<String, byte[]> fakeS3;
    private Map<String, String> fakeS3Mime;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        sessionRepository = mock(UploadSessionRepository.class);
        storagePort = mock(WorkspaceStoragePort.class);

        docs = new ConcurrentHashMap<>();
        sessions = new ConcurrentHashMap<>();
        fakeS3 = new ConcurrentHashMap<>();
        fakeS3Mime = new ConcurrentHashMap<>();

        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.bucketName()).thenReturn(BUCKET);
        when(storagePort.generatePresignedPutUrl(anyString(), anyString(), anyLong(), any(Duration.class)))
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedUpload(
                        "https://s3.example.com/" + inv.getArgument(0),
                        Map.of("Content-Type", inv.getArgument(1), "Content-Length", String.valueOf((Long) inv.getArgument(2))),
                        900L
                ));
        when(storagePort.exists(anyString())).thenAnswer(inv -> fakeS3.containsKey(inv.getArgument(0)));
        when(storagePort.headObject(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            byte[] bytes = fakeS3.get(key);
            if (bytes == null) {
                throw new StorageObjectNotFoundException("Missing: " + key);
            }
            return new WorkspaceStoragePort.StoredObjectHead(bytes.length, fakeS3Mime.getOrDefault(key, "application/pdf"), "\"etag\"");
        });
        when(storagePort.downloadBytes(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            byte[] bytes = fakeS3.get(key);
            if (bytes == null) {
                throw new StorageObjectNotFoundException("Missing: " + key);
            }
            return bytes;
        });
        doAnswer(inv -> {
            String src = inv.getArgument(0);
            String dst = inv.getArgument(1);
            byte[] bytes = fakeS3.get(src);
            if (bytes == null) {
                throw new StorageObjectNotFoundException("Missing source: " + src);
            }
            fakeS3.put(dst, bytes);
            fakeS3Mime.put(dst, fakeS3Mime.getOrDefault(src, "application/pdf"));
            return null;
        }).when(storagePort).copyObject(anyString(), anyString());
        doAnswer(inv -> {
            String key = inv.getArgument(0);
            if (fakeS3.remove(key) == null) {
                throw new StorageObjectNotFoundException("Missing delete target: " + key);
            }
            fakeS3Mime.remove(key);
            return null;
        }).when(storagePort).deleteObject(anyString());

        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            docs.put(d.getDocumentId(), d);
            return d;
        });
        when(documentRepository.findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    WorkspaceDocument d = docs.get(id);
                    return (d != null && userId.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            ? Optional.of(d) : Optional.empty();
                });
        when(documentRepository.findAndLockReusableByClerkUserIdAndSha256Hash(anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String userId = inv.getArgument(0);
                    String sha = inv.getArgument(1);
                    Collection<IngestionStatus> statuses = inv.getArgument(2);
                    return docs.values().stream()
                            .filter(d -> userId.equals(d.getClerkUserId()))
                            .filter(d -> sha.equals(d.getSha256Hash()))
                            .filter(d -> d.getDeletedAt() == null && !d.isStorageDeletePending())
                            .filter(d -> d.getIngestionStatus() != IngestionStatus.DELETED && statuses.contains(d.getIngestionStatus()))
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.lockActiveDocumentsByStorageObjectKey(anyString()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    return docs.values().stream()
                            .filter(d -> key.equals(d.getStorageObjectKey()) && d.getDeletedAt() == null)
                            .toList();
                });
        when(documentRepository.countByStorageObjectKeyAndDeletedAtIsNull(anyString()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    return docs.values().stream()
                            .filter(d -> key.equals(d.getStorageObjectKey()) && d.getDeletedAt() == null)
                            .count();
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
        UniversalUploadService universalUploadService = new DefaultUniversalUploadService(
                sessionRepository, storagePort, policy, pipeline, null
        );
        DocumentContentDeduplicationService dedupService = new DocumentContentDeduplicationService(documentRepository, storagePort);

        userDocService = new UserDocumentStorageService(
                workspaceRepository, documentRepository, storagePort, null,
                universalUploadService, dedupService, null, 900L, MAX_BYTES
        );
    }

    @Test
    @DisplayName("Exact duplicate & different filename with same bytes reuse 1 permanent S3 object and clean up staging/duplicate")
    void exactDuplicateAndDifferentFilenameReuseSingleS3Object() throws Exception {
        byte[] pdfBytes = createPdfBytes("Contract A");

        UUID doc1 = uploadAndConfirm(USER_A, "contract.pdf", pdfBytes);
        assertEquals(1, fakeS3.size());
        String key1 = docs.get(doc1).getStorageObjectKey();
        assertTrue(fakeS3.containsKey(key1));
        assertNotNull(docs.get(doc1).getSha256Hash());

        // Same bytes, different filename -> reuses key1, deletes duplicate permanent & staging
        UUID doc2 = uploadAndConfirm(USER_A, "contract_renamed.pdf", pdfBytes);
        assertEquals(key1, docs.get(doc2).getStorageObjectKey());
        assertEquals(1, fakeS3.size(), "Only 1 permanent S3 object should remain");
        assertTrue(fakeS3.containsKey(key1));

        // Ref-counted deletion: deleting doc1 preserves key1 while doc2 is active
        userDocService.deleteDocument(USER_A, doc1);
        assertTrue(fakeS3.containsKey(key1));

        // Deleting doc2 physically removes key1
        userDocService.deleteDocument(USER_A, doc2);
        assertFalse(fakeS3.containsKey(key1));
        assertEquals(0, fakeS3.size());
    }

    @Test
    @DisplayName("Same filename with different bytes does NOT deduplicate and keeps two S3 objects")
    void sameFilenameDifferentBytesDoesNotDeduplicate() throws Exception {
        UUID doc1 = uploadAndConfirm(USER_A, "contract.pdf", createPdfBytes("Version 1"));
        UUID doc2 = uploadAndConfirm(USER_A, "contract.pdf", createPdfBytes("Version 2"));

        assertNotEquals(docs.get(doc1).getSha256Hash(), docs.get(doc2).getSha256Hash());
        assertNotEquals(docs.get(doc1).getStorageObjectKey(), docs.get(doc2).getStorageObjectKey());
        assertEquals(2, fakeS3.size());
    }

    @Test
    @DisplayName("Different users uploading identical bytes never share permanent S3 objects")
    void differentUsersNeverShareObjects() throws Exception {
        byte[] sharedBytes = createPdfBytes("Confidential Matter");

        UUID docA = uploadAndConfirm(USER_A, "secret.pdf", sharedBytes);
        UUID docB = uploadAndConfirm(USER_B, "secret.pdf", sharedBytes);

        assertEquals(docs.get(docA).getSha256Hash(), docs.get(docB).getSha256Hash());
        assertNotEquals(docs.get(docA).getStorageObjectKey(), docs.get(docB).getStorageObjectKey());
        assertEquals(2, fakeS3.size());
    }

    @Test
    @DisplayName("Deleted existing document is not reused; PENDING/PROCESSING existing document with live S3 object is reused")
    void deletedNotReusedAndPendingReused() throws Exception {
        byte[] pdfBytes = createPdfBytes("Reusable Content");

        UUID doc1 = uploadAndConfirm(USER_A, "v1.pdf", pdfBytes);
        String key1 = docs.get(doc1).getStorageObjectKey();

        // Soft-delete doc1 -> doc2 must NOT reuse deleted doc1
        userDocService.deleteDocument(USER_A, doc1);
        assertEquals(0, fakeS3.size());

        UUID doc2 = uploadAndConfirm(USER_A, "v2.pdf", pdfBytes);
        String key2 = docs.get(doc2).getStorageObjectKey();
        assertNotEquals(key1, key2);
        assertEquals(1, fakeS3.size());

        // Mark doc2 as PROCESSING (simulating active OCR) -> doc3 reuses key2 safely
        docs.get(doc2).setIngestionStatus(IngestionStatus.PROCESSING);
        UUID doc3 = uploadAndConfirm(USER_A, "v3.pdf", pdfBytes);
        assertEquals(key2, docs.get(doc3).getStorageObjectKey());
        assertEquals(1, fakeS3.size());
    }

    @Test
    @DisplayName("Missing reused S3 object recovers safely by keeping newly promoted permanent object")
    void missingReusedObjectRecoversSafely() throws Exception {
        byte[] pdfBytes = createPdfBytes("Orphaned Object Test");
        UUID doc1 = uploadAndConfirm(USER_A, "doc1.pdf", pdfBytes);
        String key1 = docs.get(doc1).getStorageObjectKey();

        // Simulate missing S3 object for doc1
        fakeS3.remove(key1);

        UUID doc2 = uploadAndConfirm(USER_A, "doc2.pdf", pdfBytes);
        String key2 = docs.get(doc2).getStorageObjectKey();
        assertNotEquals(key1, key2);
        assertTrue(fakeS3.containsKey(key2));
    }

    @Test
    @DisplayName("Concurrent identical uploads for same user serialize safely and leave only 1 permanent S3 object")
    void concurrentIdenticalUploadsLeaveSingleS3Object() throws Exception {
        byte[] pdfBytes = createPdfBytes("Concurrent Upload Payload");

        InitiateDocumentUploadResponse init1 = userDocService.initiateUpload(USER_A,
                new InitiateDocumentUploadRequest("c1.pdf", "application/pdf", (long) pdfBytes.length, null, DocumentType.EVIDENCE_OTHER));
        InitiateDocumentUploadResponse init2 = userDocService.initiateUpload(USER_A,
                new InitiateDocumentUploadRequest("c2.pdf", "application/pdf", (long) pdfBytes.length, null, DocumentType.EVIDENCE_OTHER));

        fakeS3.put(init1.storageKey(), pdfBytes);
        fakeS3Mime.put(init1.storageKey(), "application/pdf");
        fakeS3.put(init2.storageKey(), pdfBytes);
        fakeS3Mime.put(init2.storageKey(), "application/pdf");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<UserDocumentResponse> task1 = () -> {
                ready.countDown();
                start.await();
                return userDocService.confirmUpload(USER_A, init1.documentId());
            };
            Callable<UserDocumentResponse> task2 = () -> {
                ready.countDown();
                start.await();
                return userDocService.confirmUpload(USER_A, init2.documentId());
            };
            Future<UserDocumentResponse> f1 = pool.submit(task1);
            Future<UserDocumentResponse> f2 = pool.submit(task2);
            ready.await();
            start.countDown();

            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, fakeS3.size(), "Concurrent identical uploads must leave exactly 1 permanent S3 object");
        assertEquals(docs.get(init1.documentId()).getStorageObjectKey(), docs.get(init2.documentId()).getStorageObjectKey());
    }

    private UUID uploadAndConfirm(String userId, String fileName, byte[] bytes) {
        InitiateDocumentUploadResponse init = userDocService.initiateUpload(userId,
                new InitiateDocumentUploadRequest(fileName, "application/pdf", (long) bytes.length, null, DocumentType.EVIDENCE_OTHER));
        fakeS3.put(init.storageKey(), bytes);
        fakeS3Mime.put(init.storageKey(), "application/pdf");
        UserDocumentResponse resp = userDocService.confirmUpload(userId, init.documentId());
        assertEquals(IngestionStatus.READY, resp.ingestionStatus());
        return init.documentId();
    }

    private static byte[] createPdfBytes(String text) throws Exception {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
