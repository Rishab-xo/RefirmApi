package com.app.refirm.workspace;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.*;
import com.app.refirm.workspace.controller.dto.CreateUploadUrlRequest;
import com.app.refirm.workspace.controller.dto.PresignedUploadUrlResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.*;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.ingestion.DocumentOkfIndexer;
import com.app.refirm.workspace.ingestion.DocumentPageExtractor;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WorkspaceAsyncIngestionConcurrencyTest {

    @Test
    @DisplayName("Concurrent async OCR completions serialize via findByWorkspaceIdAndClerkUserIdForUpdate without losing fact_ledger updates")
    void concurrentAsyncCompletionsPreserveBothFactUpdatesUnderRowLock() throws Exception {
        UUID wsId = UUID.randomUUID();
        UUID docId1 = UUID.randomUUID();
        UUID docId2 = UUID.randomUUID();
        String userId = "advocate_1";

        LegalWorkspace dbWorkspace = new LegalWorkspace();
        dbWorkspace.setWorkspaceId(wsId);
        dbWorkspace.setClerkUserId(userId);
        dbWorkspace.setFactLedger(CaseFactLedger.empty());

        Map<UUID, WorkspaceDocument> docStore = new ConcurrentHashMap<>();
        WorkspaceDocument doc1 = new WorkspaceDocument();
        doc1.setDocumentId(docId1);
        doc1.setWorkspaceId(wsId);
        doc1.setClerkUserId(userId);
        doc1.setFileName("fir.pdf");
        doc1.setDocumentType(DocumentType.FIR_CHARGESHEET);
        doc1.setStorageObjectKey("workspaces/" + wsId + "/" + docId1 + "/fir.pdf");
        docStore.put(docId1, doc1);

        WorkspaceDocument doc2 = new WorkspaceDocument();
        doc2.setDocumentId(docId2);
        doc2.setWorkspaceId(wsId);
        doc2.setClerkUserId(userId);
        doc2.setFileName("notice.pdf");
        doc2.setDocumentType(DocumentType.LEGAL_NOTICE);
        doc2.setStorageObjectKey("workspaces/" + wsId + "/" + docId2 + "/notice.pdf");
        docStore.put(docId2, doc2);

        ReentrantLock pgRowLock = new ReentrantLock();
        TransactionOperations txOps = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                try {
                    return action.doInTransaction(mock(TransactionStatus.class));
                } finally {
                    if (pgRowLock.isHeldByCurrentThread()) {
                        pgRowLock.unlock();
                    }
                }
            }
        };

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        when(wsRepo.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenAnswer(inv -> {
            pgRowLock.lock(); // Simulate PostgreSQL SELECT ... FOR UPDATE serialization across transactions
            return Optional.of(dbWorkspace);
        });
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(dbWorkspace));
        when(wsRepo.save(any(LegalWorkspace.class))).thenAnswer(inv -> {
            Thread.sleep(25); // Widen race window; without FOR UPDATE, concurrent reads would clobber version
            return inv.getArgument(0);
        });

        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(any(), eq(wsId), eq(userId)))
                .thenAnswer(inv -> Optional.ofNullable(docStore.get(inv.getArgument(0))));
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            docStore.put(d.getDocumentId(), d);
            return d;
        });

        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        when(pageRepo.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.downloadBytes(doc1.getStorageObjectKey())).thenReturn("DOC1_FIR_CONTENT_XYZ".getBytes(StandardCharsets.UTF_8));
        when(storagePort.downloadBytes(doc2.getStorageObjectKey())).thenReturn("DOC2_NOTICE_CONTENT_ABC".getBytes(StandardCharsets.UTF_8));

        DocumentPageExtractor extractor = mock(DocumentPageExtractor.class);
        when(extractor.extractPages(eq("fir.pdf"), any()))
                .thenReturn(List.of(new ExtractedPage(1, "FIR No. 122 dated 01.01.2025 registered by Ramesh against Suresh.")));
        when(extractor.extractPages(eq("notice.pdf"), any()))
                .thenReturn(List.of(new ExtractedPage(1, "Statutory Notice claiming INR 450000 damages at Jaipur.")));

        OcrQualityGate qualityGate = new OcrQualityGate();
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);
        when(indexer.indexDocument(eq("fir.pdf"), any(), any())).thenReturn(new DocumentOkfIndexer.IndexingOutput(
                DocumentOkfManifest.empty(),
                null,
                new ExtractedFacts(LegalDomain.CRIMINAL, new PartyEntity("Ramesh", null, null, null), null, List.of(), List.of(), null),
                null
        ));
        when(indexer.indexDocument(eq("notice.pdf"), any(), any())).thenReturn(new DocumentOkfIndexer.IndexingOutput(
                DocumentOkfManifest.empty(),
                null,
                new ExtractedFacts(LegalDomain.CRIMINAL, null, null, List.of(), List.of(), 450000.0),
                new ExtractedFactsDTO(null, 450000L, "Jaipur", null, null)
        ));

        WorkspaceAsyncIngestionService service = new WorkspaceAsyncIngestionService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(),
                extractor, qualityGate, indexer, null, null, storagePort, null, txOps, 900L,
                Executors.newFixedThreadPool(2), true
        );

        ExecutorService testPool = Executors.newFixedThreadPool(2);
        CountDownLatch barrier = new CountDownLatch(2);
        Future<?> f1 = testPool.submit(() -> {
            barrier.countDown();
            try { barrier.await(); } catch (InterruptedException ignored) {}
            service.processAsyncDocument(wsId, docId1, userId);
        });
        Future<?> f2 = testPool.submit(() -> {
            barrier.countDown();
            try { barrier.await(); } catch (InterruptedException ignored) {}
            service.processAsyncDocument(wsId, docId2, userId);
        });

        f1.get(10, TimeUnit.SECONDS);
        f2.get(10, TimeUnit.SECONDS);
        testPool.shutdownNow();
        service.shutdownExecutor();

        verify(wsRepo, times(2)).findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId);
        assertThat(docStore.get(docId1).getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(docStore.get(docId2).getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(dbWorkspace.getFactLedger().version()).isEqualTo(2);
        assertThat(dbWorkspace.getFactLedger().extractedFacts().claimant().name()).isEqualTo("Ramesh");
        assertThat(dbWorkspace.getFactLedger().ruleEvaluationFacts().location()).isEqualTo("Jaipur");
    }

    @Test
    @DisplayName("Presigned upload URL -> confirmUpload transitions UPLOADING -> PENDING and enforces headObject validation")
    void presignedUploadAndConfirmFlow() {
        UUID wsId = UUID.randomUUID();
        String userId = "advocate_2";

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);

        Map<UUID, WorkspaceDocument> store = new HashMap<>();
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(new LegalWorkspace()));
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            store.put(d.getDocumentId(), d);
            return d;
        });
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(any(), eq(wsId), eq(userId)))
                .thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0))));

        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.generatePresignedPutUrl(anyString(), eq("application/pdf"), eq(1024L), eq(Duration.ofSeconds(900))))
                .thenReturn(new WorkspaceStoragePort.PresignedUpload("https://r2.example/put", Map.of("Content-Type", "application/pdf"), 900L));
        when(storagePort.headObject(anyString())).thenReturn(new WorkspaceStoragePort.StoredObjectHead(1024L, "application/pdf"));

        ExecutorService directExec = mock(ExecutorService.class);
        WorkspaceAsyncIngestionService svc = new WorkspaceAsyncIngestionService(
                wsRepo, docRepo, null, new FactReconcilerService(), null, null, null, null, null,
                storagePort, null, null, 900L, directExec, false
        );

        PresignedUploadUrlResponse uploadUrl = svc.createPresignedUpload(
                wsId, userId, new CreateUploadUrlRequest("plaint.pdf", "application/pdf", 1024L, DocumentType.EVIDENCE_OTHER)
        );
        assertThat(uploadUrl.uploadUrl()).isEqualTo("https://r2.example/put");
        assertThat(store.get(uploadUrl.documentId()).getIngestionStatus()).isEqualTo(IngestionStatus.UPLOADING);

        WorkspaceDocumentDTO confirmed = svc.confirmUploadAndQueue(wsId, uploadUrl.documentId(), userId);
        assertThat(confirmed.ingestionStatus()).isEqualTo(IngestionStatus.PENDING);
        verify(directExec, times(1)).submit(any(Runnable.class));
    }

    @Test
    @DisplayName("SHA-256 cache hit ignores documents marked deleted or storage_delete_pending")
    void sha256CacheIgnoresDeletedOrPendingCleanupObjects() {
        UUID wsId = UUID.randomUUID();
        UUID deletedDocId = UUID.randomUUID();
        UUID newDocId = UUID.randomUUID();
        String userId = "advocate_3";
        byte[] content = "SAME_LEGAL_DOC_BYTES".getBytes(StandardCharsets.UTF_8);

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setFactLedger(CaseFactLedger.empty());

        WorkspaceDocument pendingDeleteDoc = new WorkspaceDocument();
        pendingDeleteDoc.setDocumentId(deletedDocId);
        pendingDeleteDoc.setWorkspaceId(wsId);
        pendingDeleteDoc.setClerkUserId(userId);
        pendingDeleteDoc.setStorageObjectKey("users/" + userId + "/documents/" + deletedDocId + "/original");
        pendingDeleteDoc.setIngestionStatus(IngestionStatus.READY);
        pendingDeleteDoc.setStorageDeletePending(true);

        WorkspaceDocument newDoc = new WorkspaceDocument();
        newDoc.setDocumentId(newDocId);
        newDoc.setWorkspaceId(wsId);
        newDoc.setClerkUserId(userId);
        newDoc.setFileName("fresh.pdf");
        newDoc.setDocumentType(DocumentType.EVIDENCE_OTHER);
        String newKey = "users/" + userId + "/documents/" + newDocId + "/original";
        newDoc.setStorageObjectKey(newKey);
        newDoc.setIngestionStatus(IngestionStatus.PENDING);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        when(wsRepo.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenReturn(Optional.of(ws));
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));

        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        when(docRepo.findByDocumentIdAndWorkspaceIdAndClerkUserId(newDocId, wsId, userId))
                .thenReturn(Optional.of(newDoc));
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                eq(userId), anyString(), anyCollection()))
                .thenReturn(Optional.of(pendingDeleteDoc));
        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        when(pageRepo.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.downloadBytes(newKey)).thenReturn(content);

        DocumentPageExtractor extractor = mock(DocumentPageExtractor.class);
        when(extractor.extractPages(eq("fresh.pdf"), any()))
                .thenReturn(List.of(new ExtractedPage(
                        1,
                        "Fresh extracted legal petition text regarding commercial lease dispute, breach of covenant, "
                                + "and interim injunction relief filed before the District Consumer Disputes Redressal Commission."
                )));

        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);
        when(indexer.indexDocument(eq("fresh.pdf"), any(), any())).thenReturn(new DocumentOkfIndexer.IndexingOutput(
                DocumentOkfManifest.empty(), null, null, null
        ));

        WorkspaceAsyncIngestionService svc = new WorkspaceAsyncIngestionService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), extractor,
                new OcrQualityGate(), indexer, null, null, storagePort, null, null,
                900L, Executors.newSingleThreadExecutor(), true
        );

        svc.processAsyncDocument(wsId, newDocId, userId);
        svc.shutdownExecutor();

        // Must NOT reuse pendingDeleteDoc's S3 key; must extract using its own newKey
        assertThat(newDoc.getStorageObjectKey()).isEqualTo(newKey);
        assertThat(newDoc.getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        verify(extractor, times(1)).extractPages(eq("fresh.pdf"), any());
    }
}
