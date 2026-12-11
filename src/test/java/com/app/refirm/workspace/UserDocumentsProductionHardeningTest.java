package com.app.refirm.workspace;

import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.ingestion.DocumentOkfIndexer;
import com.app.refirm.workspace.ingestion.DocumentPageExtractor;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.DocumentStorageObjectDeleter;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.R2StorageObjectDeleter;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserDocumentsProductionHardeningTest {

    @Test
    @DisplayName("Test 1: DocumentStorageObjectDeleter cleans unreferenced user S3 objects and protects shared keys and legacy R2 boundary")
    void userS3ObjectCleanupAndSharedKeyProtection() {
        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        R2StorageObjectDeleter r2Deleter = new R2StorageObjectDeleter(storagePort, docRepo);
        DocumentStorageObjectDeleter deleter = new DocumentStorageObjectDeleter(r2Deleter, storagePort, docRepo);

        String userKey = DocumentStorageKeys.userDocumentOriginalKey("user_a", UUID.randomUUID());

        // Shared by Document B -> must NOT delete
        when(docRepo.countByStorageObjectKeyAndDeletedAtIsNull(userKey)).thenReturn(1L);
        deleter.deleteObject(userKey);
        verify(storagePort, never()).deleteObject(userKey);

        // Zero active references -> must delete
        when(docRepo.countByStorageObjectKeyAndDeletedAtIsNull(userKey)).thenReturn(0L);
        deleter.deleteObject(userKey);
        verify(storagePort, times(1)).deleteObject(userKey);

        // Legacy workspaces/... delegates to R2StorageObjectDeleter
        String legacyKey = "workspaces/ws-1/doc-1/file.pdf";
        when(docRepo.countByStorageObjectKey(legacyKey)).thenReturn(1L);
        deleter.deleteObject(legacyKey);
        verify(storagePort, times(1)).deleteObject(legacyKey);

        // Non-document key refused
        deleter.deleteObject("precedents/sc-2024-xyz.json.gz");
        verify(storagePort, never()).deleteObject("precedents/sc-2024-xyz.json.gz");
    }

    @Test
    @DisplayName("Test 2: SHA-256 cache-hit cleans up temp user S3 object when unreferenced and preserves when still referenced")
    void sha256CacheHitCleanupRespectsActiveReferences() throws Exception {
        String userId = "user_cache_1";
        UUID wsId = UUID.randomUUID();
        UUID newDocId = UUID.randomUUID();
        UUID cachedDocId = UUID.randomUUID();
        String tempKey = DocumentStorageKeys.userDocumentOriginalKey(userId, newDocId);
        String cachedKey = DocumentStorageKeys.userDocumentOriginalKey(userId, cachedDocId);

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);

        WorkspaceDocument newDoc = new WorkspaceDocument();
        newDoc.setDocumentId(newDocId);
        newDoc.setWorkspaceId(wsId);
        newDoc.setClerkUserId(userId);
        newDoc.setFileName("contract.pdf");
        newDoc.setDocumentType(DocumentType.CONTRACT_AGREEMENT);
        newDoc.setStorageObjectKey(tempKey);
        newDoc.setIngestionStatus(IngestionStatus.PENDING);

        WorkspaceDocument cachedDoc = new WorkspaceDocument();
        cachedDoc.setDocumentId(cachedDocId);
        cachedDoc.setWorkspaceId(wsId);
        cachedDoc.setClerkUserId(userId);
        cachedDoc.setFileName("contract-orig.pdf");
        cachedDoc.setDocumentType(DocumentType.CONTRACT_AGREEMENT);
        cachedDoc.setStorageObjectKey(cachedKey);
        cachedDoc.setIngestionStatus(IngestionStatus.READY);
        cachedDoc.setTotalPages(1);
        cachedDoc.setOkfManifest(DocumentOkfManifest.empty());

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        when(wsRepo.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenReturn(Optional.of(ws));
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));

        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(newDocId, wsId, userId)).thenReturn(Optional.of(newDoc));
        when(docRepo.findById(cachedDocId)).thenReturn(Optional.of(cachedDoc));
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                eq(userId), anyString(), anyCollection())).thenReturn(Optional.of(cachedDoc));
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        when(pageRepo.findByDocumentIdOrderByPageNumberAsc(cachedDocId)).thenReturn(List.of());

        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.downloadBytes(tempKey)).thenReturn("pdf-bytes".getBytes(StandardCharsets.UTF_8));

        DocumentStorageObjectDeleter deleter = new DocumentStorageObjectDeleter(
                new R2StorageObjectDeleter(storagePort, docRepo), storagePort, docRepo);

        WorkspaceAsyncIngestionService ingestion = new WorkspaceAsyncIngestionService(
                wsRepo, docRepo, pageRepo, null, null, null, null, null, null,
                storagePort, deleter, null, 900L, Executors.newSingleThreadExecutor(), true
        );

        // Case A: tempKey is unreferenced -> deleted
        when(docRepo.countByStorageObjectKeyAndDeletedAtIsNull(tempKey)).thenReturn(0L);
        ingestion.processAsyncDocument(wsId, newDocId, userId);
        verify(storagePort, times(1)).deleteObject(tempKey);

        // Case B: tempKey still referenced by another active doc -> NOT deleted
        newDoc.setStorageObjectKey(tempKey);
        newDoc.setIngestionStatus(IngestionStatus.PENDING);
        when(docRepo.countByStorageObjectKeyAndDeletedAtIsNull(tempKey)).thenReturn(1L);
        ingestion.processAsyncDocument(wsId, newDocId, userId);
        verify(storagePort, times(1)).deleteObject(tempKey); // still only 1 from Case A
    }

    @Test
    @DisplayName("Test 3: Workspace purge deletes unreferenced user S3 objects and preserves legacy R2 and shared keys")
    void workspacePurgeCleansUserS3AndLegacyObjectsSafely() {
        String userId = "user_purge";
        UUID wsId = UUID.randomUUID();
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);

        String userS3Key = DocumentStorageKeys.userDocumentOriginalKey(userId, UUID.randomUUID());
        String sharedUserS3Key = DocumentStorageKeys.userDocumentOriginalKey(userId, UUID.randomUUID());
        String legacyKey = "workspaces/" + wsId + "/doc/legacy.pdf";

        WorkspaceDocument d1 = new WorkspaceDocument();
        d1.setDocumentId(UUID.randomUUID());
        d1.setWorkspaceId(wsId);
        d1.setClerkUserId(userId);
        d1.setStorageObjectKey(userS3Key);

        WorkspaceDocument d2 = new WorkspaceDocument();
        d2.setDocumentId(UUID.randomUUID());
        d2.setWorkspaceId(wsId);
        d2.setClerkUserId(userId);
        d2.setStorageObjectKey(sharedUserS3Key);

        WorkspaceDocument d3 = new WorkspaceDocument();
        d3.setDocumentId(UUID.randomUUID());
        d3.setWorkspaceId(wsId);
        d3.setClerkUserId(userId);
        d3.setStorageObjectKey(legacyKey);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(wsRepo.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenReturn(Optional.of(ws));

        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        when(docRepo.findAllByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(wsId, userId))
                .thenReturn(List.of(d1, d2, d3));
        when(docRepo.countByStorageObjectKey(userS3Key)).thenReturn(0L);
        when(docRepo.countByStorageObjectKeyAndDeletedAtIsNull(userS3Key)).thenReturn(0L);
        when(docRepo.countByStorageObjectKey(sharedUserS3Key)).thenReturn(1L); // shared with another workspace
        when(docRepo.countByStorageObjectKey(legacyKey)).thenReturn(0L);

        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        DocumentStorageObjectDeleter deleter = new DocumentStorageObjectDeleter(
                new R2StorageObjectDeleter(storagePort, docRepo), storagePort, docRepo);

        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, null, null, null, null, null, null,
                null, null, null, null, null, deleter
        );

        orchestrator.deleteWorkspace(wsId, userId);

        verify(storagePort, times(1)).deleteObject(userS3Key);
        verify(storagePort, times(1)).deleteObject(legacyKey);
        verify(storagePort, never()).deleteObject(sharedUserS3Key);
    }

    @Test
    @DisplayName("Test 4 & 5: Pending deletion retry handles transient/repeated S3 failures and scheduled method is configured safely")
    void pendingDeletionRetryAndSchedulerVerification() throws Exception {
        String userId = "user_retry";
        UUID docId = UUID.randomUUID();
        String key = DocumentStorageKeys.userDocumentOriginalKey(userId, docId);

        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setDocumentId(docId);
        doc.setClerkUserId(userId);
        doc.setStorageObjectKey(key);
        doc.setIngestionStatus(IngestionStatus.READY);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        when(docRepo.findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(docId, userId)).thenReturn(Optional.of(doc));
        when(docRepo.findById(docId)).thenReturn(Optional.of(doc));
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> inv.getArgument(0));
        when(docRepo.countByStorageObjectKeyAndDeletedAtIsNull(key)).thenReturn(0L);

        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.bucketName()).thenReturn("refirm-user-docs-test");
        doThrow(new DocumentStorageException("S3 temporary outage"))
                .doThrow(new DocumentStorageException("S3 still down"))
                .doNothing()
                .when(storagePort).deleteObject(key);

        UserDocumentStorageService service = new UserDocumentStorageService(
                wsRepo, docRepo, storagePort, null, null, 900L, 78_643_200L);

        // 1. Delete succeeds in DB, S3 fails -> storageDeletePending = true
        service.deleteDocument(userId, docId);
        assertNotNull(doc.getDeletedAt());
        assertEquals(IngestionStatus.DELETED, doc.getIngestionStatus());
        assertTrue(doc.isStorageDeletePending());

        // 2. Repeated S3 failure during retry -> remains pending, does not throw
        when(docRepo.findByStorageDeletePendingTrueOrderByDeletedAtAsc()).thenReturn(List.of(doc));
        int resolvedOnFailure = service.retryPendingStorageDeletions();
        assertEquals(0, resolvedOnFailure);
        assertTrue(doc.isStorageDeletePending());

        // 3. Scheduled sweep succeeds on 3rd attempt -> clears storageDeletePending = false
        service.scheduledRetryPendingStorageDeletions();
        assertFalse(doc.isStorageDeletePending());

        // Verify @Scheduled annotation & configurable property
        Method scheduledMethod = UserDocumentStorageService.class.getMethod("scheduledRetryPendingStorageDeletions");
        Scheduled scheduled = scheduledMethod.getAnnotation(Scheduled.class);
        assertNotNull(scheduled);
        assertEquals("${app.storage.document.delete-retry-interval-ms:300000}", scheduled.fixedDelayString());
    }

    @Test
    @DisplayName("Test 6: Delete during in-flight OCR never turns deleted document back into READY, active context, or page rows")
    void deleteDuringOcrRaceLeavesDocumentDeleted() throws Exception {
        String userId = "user_race";
        UUID wsId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        String key = DocumentStorageKeys.userDocumentOriginalKey(userId, docId);

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);

        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setDocumentId(docId);
        doc.setWorkspaceId(wsId);
        doc.setClerkUserId(userId);
        doc.setFileName("evidence.pdf");
        doc.setDocumentType(DocumentType.EVIDENCE_OTHER);
        doc.setStorageObjectKey(key);
        doc.setIngestionStatus(IngestionStatus.PENDING);
        doc.setIncludedInCaseContext(false);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        when(wsRepo.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenReturn(Optional.of(ws));
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));

        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(docId, wsId, userId)).thenReturn(Optional.of(doc));
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.downloadBytes(key)).thenReturn("pdf".getBytes(StandardCharsets.UTF_8));

        // Simulate user deleting the document while OCR extraction is in progress
        DocumentPageExtractor extractor = (name, bytes) -> {
            doc.setDeletedAt(Instant.now());
            doc.setIngestionStatus(IngestionStatus.DELETED);
            doc.setIncludedInCaseContext(false);
            return List.of(new ExtractedPage(1, "Extracted confidential legal evidence text exceeding forty alphanumeric characters for quality gate.", "PDFBOX", false));
        };
        OcrQualityGate qualityGate = new OcrQualityGate();
        DocumentOkfIndexer okfIndexer = mock(DocumentOkfIndexer.class);

        WorkspaceAsyncIngestionService ingestion = new WorkspaceAsyncIngestionService(
                wsRepo, docRepo, pageRepo, null, extractor, qualityGate, okfIndexer, null, null,
                storagePort, null, null, 900L, Executors.newSingleThreadExecutor(), true
        );

        ingestion.processAsyncDocument(wsId, docId, userId);

        assertNotNull(doc.getDeletedAt());
        assertEquals(IngestionStatus.DELETED, doc.getIngestionStatus());
        assertFalse(doc.isIncludedInCaseContext());
        verify(pageRepo, never()).saveAll(any());
    }
}
