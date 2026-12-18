package com.app.refirm.upload;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.model.UploadSessionStatus;
import com.app.refirm.upload.repository.UploadSessionRepository;
import com.app.refirm.upload.service.StagingUploadCleanupJob;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StagingUploadCleanupJobTest {

    private static final String USER_1 = "user_clerk_1";
    private static final int BATCH_SIZE = 50;

    private UploadSessionRepository sessionRepository;
    private WorkspaceStoragePort storagePort;
    private StagingUploadCleanupJob cleanupJob;
    private Map<UUID, UploadSession> sessions;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(UploadSessionRepository.class);
        storagePort = mock(WorkspaceStoragePort.class);
        cleanupJob = new StagingUploadCleanupJob(sessionRepository, storagePort, BATCH_SIZE);
        sessions = new ConcurrentHashMap<>();

        when(storagePort.isConfigured()).thenReturn(true);

        when(sessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> {
            UploadSession s = inv.getArgument(0);
            sessions.put(s.getUploadSessionId(), s);
            return s;
        });
        when(sessionRepository.findById(any(UUID.class)))
                .thenAnswer(inv -> Optional.ofNullable(sessions.get(inv.getArgument(0))));

        when(sessionRepository.findByStatusAndExpiresAtBeforeOrderByExpiresAtAsc(
                eq(UploadSessionStatus.INITIATED), any(Instant.class), any(Pageable.class)))
                .thenAnswer(inv -> {
                    Instant cutoff = inv.getArgument(1);
                    Pageable pageable = inv.getArgument(2);
                    return sessions.values().stream()
                            .filter(s -> s.getStatus() == UploadSessionStatus.INITIATED
                                    && s.getExpiresAt() != null
                                    && s.getExpiresAt().isBefore(cutoff))
                            .sorted(Comparator.comparing(UploadSession::getExpiresAt))
                            .limit(pageable.getPageSize())
                            .toList();
                });

        when(sessionRepository.findByStagingCleanupPendingTrueOrderByUpdatedAtAsc(any(Pageable.class)))
                .thenAnswer(inv -> {
                    Pageable pageable = inv.getArgument(0);
                    return sessions.values().stream()
                            .filter(UploadSession::isStagingCleanupPending)
                            .sorted(Comparator.comparing(UploadSession::getUpdatedAt))
                            .limit(pageable.getPageSize())
                            .toList();
                });
    }

    @Test
    @DisplayName("Test 1: Expired INITIATED session deletes staging object, sets EXPIRED, and clears pending flag")
    void expiredInitiatedSessionDeletesStaging() {
        UploadSession expired = newSession(UploadSessionStatus.INITIATED, Instant.now().minusSeconds(60), false);
        sessions.put(expired.getUploadSessionId(), expired);

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(1, resolved);
        verify(storagePort).deleteObject(expired.getStagingKey());
        assertEquals(UploadSessionStatus.EXPIRED, expired.getStatus());
        assertFalse(expired.isStagingCleanupPending());
    }

    @Test
    @DisplayName("Test 2: Expired INITIATED session treats StorageObjectNotFoundException as successful cleanup")
    void expiredSessionMissingStagingObjectTreatedAsCleaned() {
        UploadSession expired = newSession(UploadSessionStatus.INITIATED, Instant.now().minusSeconds(60), false);
        sessions.put(expired.getUploadSessionId(), expired);
        doThrow(new StorageObjectNotFoundException("Already gone"))
                .when(storagePort).deleteObject(expired.getStagingKey());

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(1, resolved);
        assertEquals(UploadSessionStatus.EXPIRED, expired.getStatus());
        assertFalse(expired.isStagingCleanupPending());
    }

    @Test
    @DisplayName("Test 3 & 4: Failed staging delete leaves session retryable and clears pending flag on subsequent success")
    void failedDeleteRemainsRetryableAndClearsOnRetry() {
        UploadSession expired = newSession(UploadSessionStatus.INITIATED, Instant.now().minusSeconds(60), false);
        sessions.put(expired.getUploadSessionId(), expired);

        doThrow(new DocumentStorageException("Transient S3 503"))
                .when(storagePort).deleteObject(expired.getStagingKey());

        int firstRun = cleanupJob.cleanupAbandonedStagingUploads();
        assertEquals(0, firstRun);
        assertEquals(UploadSessionStatus.EXPIRED, expired.getStatus());
        assertTrue(expired.isStagingCleanupPending());

        // Next scheduled run succeeds
        doNothing().when(storagePort).deleteObject(expired.getStagingKey());
        int secondRun = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(1, secondRun);
        assertEquals(UploadSessionStatus.EXPIRED, expired.getStatus());
        assertFalse(expired.isStagingCleanupPending());
    }

    @Test
    @DisplayName("Tests 5, 6, 7: Terminal states (PROMOTED, REJECTED, CANCELLED) with pending cleanup delete staging without altering status")
    void terminalStatesPreserveStatusWhileClearingPendingCleanup() {
        UploadSession promoted = newSession(UploadSessionStatus.PROMOTED, Instant.now().plusSeconds(600), true);
        UploadSession rejected = newSession(UploadSessionStatus.REJECTED, Instant.now().plusSeconds(600), true);
        UploadSession cancelled = newSession(UploadSessionStatus.CANCELLED, Instant.now().plusSeconds(600), true);

        sessions.put(promoted.getUploadSessionId(), promoted);
        sessions.put(rejected.getUploadSessionId(), rejected);
        sessions.put(cancelled.getUploadSessionId(), cancelled);

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(3, resolved);
        verify(storagePort).deleteObject(promoted.getStagingKey());
        verify(storagePort).deleteObject(rejected.getStagingKey());
        verify(storagePort).deleteObject(cancelled.getStagingKey());

        assertEquals(UploadSessionStatus.PROMOTED, promoted.getStatus());
        assertFalse(promoted.isStagingCleanupPending());

        assertEquals(UploadSessionStatus.REJECTED, rejected.getStatus());
        assertFalse(rejected.isStagingCleanupPending());

        assertEquals(UploadSessionStatus.CANCELLED, cancelled.getStatus());
        assertFalse(cancelled.isStagingCleanupPending());
    }

    @Test
    @DisplayName("Test 8: Invalid or non-staging key never invokes S3 delete")
    void invalidNonStagingKeyNeverCallsS3Delete() {
        UploadSession evilExpired = newSession(UploadSessionStatus.INITIATED, Instant.now().minusSeconds(60), false);
        evilExpired.setStagingKey("users/" + USER_1 + "/documents/" + UUID.randomUUID() + "/original");
        sessions.put(evilExpired.getUploadSessionId(), evilExpired);

        UploadSession evilPending = newSession(UploadSessionStatus.REJECTED, Instant.now().plusSeconds(60), true);
        evilPending.setStagingKey("../outside/bucket");
        sessions.put(evilPending.getUploadSessionId(), evilPending);

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(0, resolved);
        verify(storagePort, never()).deleteObject(anyString());
        assertEquals(UploadSessionStatus.EXPIRED, evilExpired.getStatus());
        assertTrue(evilExpired.isStagingCleanupPending());
    }

    @Test
    @DisplayName("Test 9: Bounded batch size is enforced and one failure does not block other sessions")
    void boundedBatchAndFailureIsolation() {
        UploadSession failing = newSession(UploadSessionStatus.INITIATED, Instant.now().minusSeconds(120), false);
        UploadSession succeeding = newSession(UploadSessionStatus.INITIATED, Instant.now().minusSeconds(60), false);
        sessions.put(failing.getUploadSessionId(), failing);
        sessions.put(succeeding.getUploadSessionId(), succeeding);

        doThrow(new DocumentStorageException("S3 timeout")).when(storagePort).deleteObject(failing.getStagingKey());
        doNothing().when(storagePort).deleteObject(succeeding.getStagingKey());

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(1, resolved);
        assertTrue(failing.isStagingCleanupPending());
        assertFalse(succeeding.isStagingCleanupPending());
        assertEquals(UploadSessionStatus.EXPIRED, succeeding.getStatus());

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(sessionRepository, atLeastOnce()).findByStatusAndExpiresAtBeforeOrderByExpiresAtAsc(
                eq(UploadSessionStatus.INITIATED), any(Instant.class), pageableCaptor.capture());
        assertEquals(BATCH_SIZE, pageableCaptor.getValue().getPageSize());
    }

    @Test
    @DisplayName("Test 10: 120 expired sessions with batch size 50 drain in 3 rounds")
    void drains120SessionsAcrossMultipleRounds() {
        for (int i = 0; i < 120; i++) {
            UploadSession s = newSession(
                    UploadSessionStatus.INITIATED,
                    Instant.now().minusSeconds(60 + i),
                    false
            );
            sessions.put(s.getUploadSessionId(), s);
        }

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(120, resolved);
        assertTrue(sessions.values().stream().allMatch(s -> s.getStatus() == UploadSessionStatus.EXPIRED));
        assertTrue(sessions.values().stream().noneMatch(UploadSession::isStagingCleanupPending));
        // 3 productive rounds (50 + 50 + 20) + 1 empty round that stops the loop
        verify(sessionRepository, times(4))
                .findByStatusAndExpiresAtBeforeOrderByExpiresAtAsc(
                        eq(UploadSessionStatus.INITIATED), any(Instant.class), any(Pageable.class));
    }

    @Test
    @DisplayName("Test 11: Permanent failures stop immediately when zero progress occurs")
    void permanentFailuresStopOnZeroProgress() {
        UploadSession failing = newSession(UploadSessionStatus.REJECTED, Instant.now().plusSeconds(60), true);
        sessions.put(failing.getUploadSessionId(), failing);
        doThrow(new DocumentStorageException("Permanent S3 failure"))
                .when(storagePort).deleteObject(failing.getStagingKey());

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(0, resolved);
        verify(sessionRepository, times(1))
                .findByStagingCleanupPendingTrueOrderByUpdatedAtAsc(any(Pageable.class));
    }

    @Test
    @DisplayName("Test 12: Round cap is honored when backlog exceeds maxRounds * batchSize")
    void roundCapIsHonored() {
        StagingUploadCleanupJob cappedJob = new StagingUploadCleanupJob(sessionRepository, storagePort, BATCH_SIZE, 2);
        for (int i = 0; i < 120; i++) {
            UploadSession s = newSession(
                    UploadSessionStatus.INITIATED,
                    Instant.now().minusSeconds(60 + i),
                    false
            );
            sessions.put(s.getUploadSessionId(), s);
        }

        int resolved = cappedJob.cleanupAbandonedStagingUploads();

        assertEquals(100, resolved);
        verify(sessionRepository, times(2))
                .findByStatusAndExpiresAtBeforeOrderByExpiresAtAsc(
                        eq(UploadSessionStatus.INITIATED), any(Instant.class), any(Pageable.class));
    }

    @Test
    @DisplayName("Test 13: Failed pending cleanup retry rotates updatedAt behind newer work")
    void failedPendingRetryUpdatesUpdatedAt() {
        Instant oldUpdatedAt = Instant.now().minusSeconds(3600);
        UploadSession failing = newSession(UploadSessionStatus.REJECTED, Instant.now().plusSeconds(60), true);
        failing.setUpdatedAt(oldUpdatedAt);
        sessions.put(failing.getUploadSessionId(), failing);

        doThrow(new DocumentStorageException("Transient S3 error"))
                .when(storagePort).deleteObject(failing.getStagingKey());

        int resolved = cleanupJob.cleanupAbandonedStagingUploads();

        assertEquals(0, resolved);
        assertTrue(failing.isStagingCleanupPending());
        assertTrue(failing.getUpdatedAt().isAfter(oldUpdatedAt));
    }

    private static UploadSession newSession(UploadSessionStatus status, Instant expiresAt, boolean pendingCleanup) {
        UUID id = UUID.randomUUID();
        UploadSession s = new UploadSession();
        s.setUploadSessionId(id);
        s.setClerkUserId(USER_1);
        s.setOriginalFilename("doc.pdf");
        s.setContentType("application/pdf");
        s.setExpectedContentLength(1024L);
        s.setStagingKey(DocumentStorageKeys.stagingRawKey(USER_1, id));
        s.setStatus(status);
        s.setStagingCleanupPending(pendingCleanup);
        s.setCreatedAt(Instant.now().minusSeconds(3600));
        s.setUpdatedAt(Instant.now().minusSeconds(1800));
        s.setExpiresAt(expiresAt);
        return s;
    }
}
