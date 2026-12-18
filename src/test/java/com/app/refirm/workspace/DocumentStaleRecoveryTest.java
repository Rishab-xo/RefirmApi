package com.app.refirm.workspace;

import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DocumentStaleRecoveryTest {

    private static final String USER_ID = "user_doc_stale";

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceDocumentPageRepository pageRepository;
    private FactReconcilerService factReconcilerService;
    private WorkspaceAsyncIngestionService ingestionService;
    private WorkspaceOrchestratorService orchestratorService;

    private UUID workspaceId;
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        pageRepository = mock(WorkspaceDocumentPageRepository.class);
        factReconcilerService = mock(FactReconcilerService.class);

        ingestionService = new WorkspaceAsyncIngestionService(
                workspaceRepository,
                documentRepository,
                pageRepository,
                factReconcilerService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                900L,
                Executors.newSingleThreadExecutor(),
                true
        );

        orchestratorService = new WorkspaceOrchestratorService(
                workspaceRepository,
                documentRepository,
                pageRepository,
                factReconcilerService,
                mock(TriagePipelineOrchestrator.class),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );

        workspaceId = UUID.randomUUID();
        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(USER_ID);

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, USER_ID))
                .thenReturn(Optional.of(workspace));
    }

    @Test
    @DisplayName("Startup/sweep recovery transitions stale PROCESSING and UPLOADING via conditional updates")
    void startupRecoveryUsesConditionalUpdates() {
        when(documentRepository.markStaleDocumentsFailed(
                eq(IngestionStatus.PROCESSING),
                eq(IngestionStatus.FAILED),
                eq(WorkspaceAsyncIngestionService.STALE_PROCESSING_FAILURE_REASON),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(2);
        when(documentRepository.markStaleDocumentsFailed(
                eq(IngestionStatus.UPLOADING),
                eq(IngestionStatus.FAILED),
                eq(WorkspaceAsyncIngestionService.STALE_UPLOADING_FAILURE_REASON),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);

        ingestionService.recoverStaleJobs();

        verify(documentRepository).markStaleDocumentsFailed(
                eq(IngestionStatus.PROCESSING),
                eq(IngestionStatus.FAILED),
                eq(WorkspaceAsyncIngestionService.STALE_PROCESSING_FAILURE_REASON),
                any(Instant.class),
                any(Instant.class)
        );
        verify(documentRepository).markStaleDocumentsFailed(
                eq(IngestionStatus.UPLOADING),
                eq(IngestionStatus.FAILED),
                eq(WorkspaceAsyncIngestionService.STALE_UPLOADING_FAILURE_REASON),
                any(Instant.class),
                any(Instant.class)
        );
        verify(documentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("Fresh PROCESSING and UPLOADING documents trigger no conditional update and no re-read on list")
    void freshDocumentsPerformNoRecoveryOrReread() {
        WorkspaceDocument freshProcessing = doc(IngestionStatus.PROCESSING, Instant.now().minus(5, ChronoUnit.MINUTES));
        WorkspaceDocument freshUploading = doc(IngestionStatus.UPLOADING, Instant.now().minus(30, ChronoUnit.MINUTES));

        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, USER_ID))
                .thenReturn(List.of(freshProcessing, freshUploading));

        List<WorkspaceDocumentDTO> result = orchestratorService.listWorkspaceDocuments(
                workspaceId, USER_ID, ingestionService);

        assertEquals(2, result.size());
        verify(documentRepository, times(1))
                .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, USER_ID);
        verify(documentRepository, never()).markStaleDocumentsFailedByIdsAndUser(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Stale PROCESSING and UPLOADING documents trigger scoped conditional update and single re-read on list")
    void staleDocumentsTriggerScopedUpdateAndSingleReread() {
        WorkspaceDocument staleProc = doc(IngestionStatus.PROCESSING, Instant.now().minus(20, ChronoUnit.MINUTES));
        WorkspaceDocument staleUpload = doc(IngestionStatus.UPLOADING, Instant.now().minus(65, ChronoUnit.MINUTES));
        WorkspaceDocument recoveredProc = doc(IngestionStatus.FAILED, Instant.now());
        recoveredProc.setDocumentId(staleProc.getDocumentId());
        recoveredProc.setFailureReason(WorkspaceAsyncIngestionService.STALE_PROCESSING_FAILURE_REASON);
        WorkspaceDocument recoveredUpload = doc(IngestionStatus.FAILED, Instant.now());
        recoveredUpload.setDocumentId(staleUpload.getDocumentId());
        recoveredUpload.setFailureReason(WorkspaceAsyncIngestionService.STALE_UPLOADING_FAILURE_REASON);

        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, USER_ID))
                .thenReturn(List.of(staleProc, staleUpload))
                .thenReturn(List.of(recoveredProc, recoveredUpload));
        when(documentRepository.markStaleDocumentsFailedByIdsAndUser(
                eq(List.of(staleProc.getDocumentId())),
                eq(USER_ID),
                eq(IngestionStatus.PROCESSING),
                eq(IngestionStatus.FAILED),
                eq(WorkspaceAsyncIngestionService.STALE_PROCESSING_FAILURE_REASON),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);
        when(documentRepository.markStaleDocumentsFailedByIdsAndUser(
                eq(List.of(staleUpload.getDocumentId())),
                eq(USER_ID),
                eq(IngestionStatus.UPLOADING),
                eq(IngestionStatus.FAILED),
                eq(WorkspaceAsyncIngestionService.STALE_UPLOADING_FAILURE_REASON),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);

        List<WorkspaceDocumentDTO> result = orchestratorService.listWorkspaceDocuments(
                workspaceId, USER_ID, ingestionService);

        assertEquals(2, result.size());
        assertEquals(IngestionStatus.FAILED, result.get(0).ingestionStatus());
        assertEquals(IngestionStatus.FAILED, result.get(1).ingestionStatus());
        verify(documentRepository, times(2))
                .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, USER_ID);
    }

    @Test
    @DisplayName("Conditional update returning zero (already changed by another process) does not re-read")
    void conditionalUpdateZeroDoesNotReread() {
        WorkspaceDocument staleProc = doc(IngestionStatus.PROCESSING, Instant.now().minus(20, ChronoUnit.MINUTES));

        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, USER_ID))
                .thenReturn(List.of(staleProc));
        when(documentRepository.markStaleDocumentsFailedByIdsAndUser(
                any(), any(), any(), any(), any(), any(), any())).thenReturn(0);

        List<WorkspaceDocumentDTO> result = orchestratorService.listWorkspaceDocuments(
                workspaceId, USER_ID, ingestionService);

        assertEquals(1, result.size());
        verify(documentRepository, times(1))
                .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, USER_ID);
    }

    @Test
    @DisplayName("Locally in-flight PROCESSING document is never marked stale by request-time or sweep recovery")
    void inFlightProcessingDocumentIsProtected() throws Exception {
        WorkspaceDocument inFlightDoc = doc(IngestionStatus.PROCESSING, Instant.now().minus(25, ChronoUnit.MINUTES));
        UUID docId = inFlightDoc.getDocumentId();

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(documentRepository.findByDocumentIdAndWorkspaceIdAndClerkUserId(docId, workspaceId, USER_ID))
                .thenAnswer(inv -> {
                    entered.countDown();
                    release.await(5, TimeUnit.SECONDS);
                    return Optional.of(inFlightDoc);
                });
        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            bg.submit(() -> ingestionService.processAsyncDocument(workspaceId, docId, USER_ID));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(ingestionService.isDocumentInFlight(docId));

            int recovered = ingestionService.recoverStaleDocumentsIfNeeded(USER_ID, List.of(inFlightDoc));
            assertEquals(0, recovered);
            verify(documentRepository, never()).markStaleDocumentsFailedByIdsAndUser(
                    any(), any(), any(), any(), any(), any(), any());

            ingestionService.recoverStaleJobs();
            verify(documentRepository).markStaleDocumentsFailedExcludingIds(
                    eq(IngestionStatus.PROCESSING),
                    eq(IngestionStatus.FAILED),
                    eq(WorkspaceAsyncIngestionService.STALE_PROCESSING_FAILURE_REASON),
                    any(Instant.class),
                    any(Instant.class),
                    argThat(ids -> ids.contains(docId))
            );
        } finally {
            release.countDown();
            bg.shutdownNow();
        }
    }

    private WorkspaceDocument doc(IngestionStatus status, Instant updatedAt) {
        WorkspaceDocument d = new WorkspaceDocument();
        d.setDocumentId(UUID.randomUUID());
        d.setWorkspaceId(workspaceId);
        d.setClerkUserId(USER_ID);
        d.setFileName("evidence.pdf");
        d.setIngestionStatus(status);
        d.setUpdatedAt(updatedAt);
        d.setCreatedAt(updatedAt);
        return d;
    }
}
