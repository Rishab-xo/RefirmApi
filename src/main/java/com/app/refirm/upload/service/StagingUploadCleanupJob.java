package com.app.refirm.upload.service;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.model.UploadSessionStatus;
import com.app.refirm.upload.repository.UploadSessionRepository;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Scheduled cleanup job responsible exclusively for removing abandoned or pending
 * staging S3 objects ({@code staging/{userId}/{uploadSessionId}/raw}).
 * <p>
 * Defense-in-depth note: In addition to this application-level cleanup job, an AWS S3
 * lifecycle rule expiring objects under the {@code staging/} prefix after ~24 hours is
 * recommended in production infrastructure.
 */
@Service
public class StagingUploadCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(StagingUploadCleanupJob.class);
    private static final int DEFAULT_BATCH_SIZE = 50;
    private static final int MAX_BATCH_SIZE = 100;
    private static final int DEFAULT_MAX_ROUNDS = 20;

    private final UploadSessionRepository sessionRepository;
    private final WorkspaceStoragePort storagePort;
    private final TransactionOperations transactionOperations;
    private final int batchSize;
    private final int maxRounds;

    @Autowired
    public StagingUploadCleanupJob(
            UploadSessionRepository sessionRepository,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Value("${app.upload.cleanup-batch-size:50}") int batchSize,
            @Value("${refirm.maintenance.staging-cleanup-max-rounds:20}") int maxRounds
    ) {
        this.sessionRepository = sessionRepository;
        this.storagePort = storagePort;
        this.transactionOperations = transactionOperations;
        this.batchSize = normalizeBatchSize(batchSize);
        this.maxRounds = normalizeMaxRounds(maxRounds);
    }

    public StagingUploadCleanupJob(
            UploadSessionRepository sessionRepository,
            WorkspaceStoragePort storagePort,
            int batchSize
    ) {
        this(sessionRepository, storagePort, null, batchSize, DEFAULT_MAX_ROUNDS);
    }

    public StagingUploadCleanupJob(
            UploadSessionRepository sessionRepository,
            WorkspaceStoragePort storagePort,
            int batchSize,
            int maxRounds
    ) {
        this(sessionRepository, storagePort, null, batchSize, maxRounds);
    }

    /**
     * Executes a bounded multi-round sweep of expired {@code INITIATED} sessions and sessions with
     * {@code stagingCleanupPending = true}, stopping when a round makes no progress or when
     * {@code maxRounds} is reached.
     *
     * @return number of sessions whose staging cleanup was resolved in this sweep
     */
    public int cleanupAbandonedStagingUploads() {
        if (storagePort == null || !storagePort.isConfigured()) {
            log.debug("Skipping staging upload cleanup — storage port is not configured.");
            return 0;
        }

        int totalResolved = 0;
        int rounds = 0;
        boolean hitRoundCap = false;
        while (rounds < maxRounds) {
            rounds++;
            int resolvedInRound = runCleanupBatch();
            totalResolved += resolvedInRound;
            if (resolvedInRound == 0) {
                break;
            }
            if (rounds == maxRounds) {
                hitRoundCap = true;
            }
        }
        if (hitRoundCap) {
            log.warn("Staging upload cleanup reached maxRounds={} (resolved={}); remaining work deferred to next sweep.",
                    maxRounds, totalResolved);
        } else {
            log.debug("Staging upload cleanup completed in {} round(s): resolved={}", rounds, totalResolved);
        }
        return totalResolved;
    }

    private int runCleanupBatch() {
        Instant now = Instant.now();
        log.debug("Starting staging upload cleanup batch: batchSize={}, cutoff={}", batchSize, now);

        int resolved = 0;
        Set<UUID> processedInSweep = new HashSet<>();

        List<UploadSession> expiredSessions = sessionRepository
                .findByStatusAndExpiresAtBeforeOrderByExpiresAtAsc(
                        UploadSessionStatus.INITIATED, now, PageRequest.of(0, batchSize));

        if (expiredSessions != null) {
            for (UploadSession candidate : expiredSessions) {
                if (candidate == null || candidate.getUploadSessionId() == null) {
                    continue;
                }
                processedInSweep.add(candidate.getUploadSessionId());
                if (processExpiredSession(candidate.getUploadSessionId(), now)) {
                    resolved++;
                }
            }
        }

        List<UploadSession> pendingSessions = sessionRepository
                .findByStagingCleanupPendingTrueOrderByUpdatedAtAsc(PageRequest.of(0, batchSize));

        if (pendingSessions != null) {
            for (UploadSession candidate : pendingSessions) {
                if (candidate == null || candidate.getUploadSessionId() == null) {
                    continue;
                }
                if (processedInSweep.contains(candidate.getUploadSessionId())) {
                    continue;
                }
                if (processPendingCleanupSession(candidate.getUploadSessionId())) {
                    resolved++;
                }
            }
        }

        log.debug("Staging upload cleanup completed: resolved={}", resolved);
        return resolved;
    }

    private boolean processExpiredSession(UUID sessionId, Instant cutoff) {
        UploadSession fresh = executeInTransaction(() -> sessionRepository.findById(sessionId).orElse(null));
        if (fresh == null
                || fresh.getStatus() != UploadSessionStatus.INITIATED
                || fresh.getExpiresAt() == null
                || !fresh.getExpiresAt().isBefore(cutoff)) {
            return false;
        }

        log.info("Expired upload session found: uploadSessionId={}, userId={}, stagingKey={}, status={}",
                fresh.getUploadSessionId(), fresh.getClerkUserId(), fresh.getStagingKey(), fresh.getStatus());

        if (!isValidStagingKey(fresh)) {
            executeInTransaction(() -> {
                sessionRepository.findById(sessionId).ifPresent(s -> {
                    s.setStatus(UploadSessionStatus.EXPIRED);
                    s.setStagingCleanupPending(true);
                    sessionRepository.save(s);
                });
                return null;
            });
            return false;
        }

        boolean deleted = deleteStagingObjectSafely(fresh);
        executeInTransaction(() -> {
            sessionRepository.findById(sessionId).ifPresent(s -> {
                if (s.getStatus() == UploadSessionStatus.INITIATED) {
                    s.setStatus(UploadSessionStatus.EXPIRED);
                    s.setStagingCleanupPending(!deleted);
                    sessionRepository.save(s);
                }
            });
            return null;
        });
        return deleted;
    }

    private boolean processPendingCleanupSession(UUID sessionId) {
        UploadSession fresh = executeInTransaction(() -> sessionRepository.findById(sessionId).orElse(null));
        if (fresh == null || !fresh.isStagingCleanupPending()) {
            return false;
        }

        if (!isValidStagingKey(fresh)) {
            return false;
        }

        boolean deleted = deleteStagingObjectSafely(fresh);
        if (!deleted) {
            log.warn("Staging cleanup retry pending: uploadSessionId={}, userId={}, stagingKey={}, status={}",
                    fresh.getUploadSessionId(), fresh.getClerkUserId(), fresh.getStagingKey(), fresh.getStatus());
            executeInTransaction(() -> {
                sessionRepository.findById(sessionId).ifPresent(s -> {
                    if (s.isStagingCleanupPending()) {
                        s.setUpdatedAt(Instant.now());
                        sessionRepository.save(s);
                    }
                });
                return null;
            });
            return false;
        }

        executeInTransaction(() -> {
            sessionRepository.findById(sessionId).ifPresent(s -> {
                s.setStagingCleanupPending(false);
                sessionRepository.save(s);
            });
            return null;
        });
        return true;
    }

    private boolean isValidStagingKey(UploadSession session) {
        String stagingKey = session.getStagingKey();
        if (!DocumentStorageKeys.isStagingRawKey(stagingKey)) {
            log.warn("Invalid staging key encountered; refusing S3 delete: uploadSessionId={}, userId={}, stagingKey={}, status={}",
                    session.getUploadSessionId(), session.getClerkUserId(), stagingKey, session.getStatus());
            return false;
        }
        return true;
    }

    private boolean deleteStagingObjectSafely(UploadSession session) {
        try {
            storagePort.deleteObject(session.getStagingKey());
            log.info("Staging object cleanup succeeded: uploadSessionId={}, userId={}, stagingKey={}, status={}",
                    session.getUploadSessionId(), session.getClerkUserId(), session.getStagingKey(), session.getStatus());
            return true;
        } catch (StorageObjectNotFoundException missing) {
            log.info("Staging object already absent: uploadSessionId={}, userId={}, stagingKey={}, status={}",
                    session.getUploadSessionId(), session.getClerkUserId(), session.getStagingKey(), session.getStatus());
            return true;
        } catch (Exception e) {
            log.warn("Staging object cleanup failed: uploadSessionId={}, userId={}, stagingKey={}, status={}, reason={}",
                    session.getUploadSessionId(), session.getClerkUserId(), session.getStagingKey(),
                    session.getStatus(), e.getMessage());
            return false;
        }
    }

    private static int normalizeBatchSize(int batchSize) {
        if (batchSize <= 0) {
            return DEFAULT_BATCH_SIZE;
        }
        return Math.min(batchSize, MAX_BATCH_SIZE);
    }

    private static int normalizeMaxRounds(int maxRounds) {
        return maxRounds > 0 ? maxRounds : DEFAULT_MAX_ROUNDS;
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }
}
