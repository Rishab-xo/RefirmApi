package com.app.refirm.workspace.service;

import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Domain-level content deduplication helper for user-owned documents.
 * <p>
 * Scopes reuse strictly to the same {@code clerkUserId} and never exposes one user's
 * S3 object to another user. Uses striped in-JVM locking plus optional PostgreSQL
 * transaction-scoped advisory locks and {@code PESSIMISTIC_WRITE} row locks to handle
 * concurrent identical uploads safely.
 */
@Service
public class DocumentContentDeduplicationService {

    private static final Logger log = LoggerFactory.getLogger(DocumentContentDeduplicationService.class);

    static final List<IngestionStatus> REUSABLE_STATUSES = List.of(
            IngestionStatus.PENDING,
            IngestionStatus.PROCESSING,
            IngestionStatus.READY,
            IngestionStatus.READY_WITH_WARNINGS
    );

    private static final int LOCK_STRIPES = 256;

    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceStoragePort storagePort;
    private final EntityManager entityManager;
    private final ConcurrentHashMap<Integer, ReentrantLock> stripedLocks = new ConcurrentHashMap<>();

    @Autowired
    public DocumentContentDeduplicationService(
            WorkspaceDocumentRepository documentRepository,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            @Autowired(required = false) EntityManager entityManager
    ) {
        this.documentRepository = documentRepository;
        this.storagePort = storagePort;
        this.entityManager = entityManager;
    }

    public DocumentContentDeduplicationService(
            WorkspaceDocumentRepository documentRepository,
            WorkspaceStoragePort storagePort
    ) {
        this(documentRepository, storagePort, null);
    }

    /**
     * Serializes concurrent uploads of the same {@code (clerkUserId, sha256Hash)} within this JVM.
     */
    public <T> T executeUnderContentLock(String clerkUserId, String sha256Hash, Supplier<T> action) {
        if (clerkUserId == null || clerkUserId.isBlank() || sha256Hash == null || sha256Hash.isBlank()) {
            return action.get();
        }
        int stripe = Math.floorMod((clerkUserId + ":" + sha256Hash).hashCode(), LOCK_STRIPES);
        ReentrantLock lock = stripedLocks.computeIfAbsent(stripe, k -> new ReentrantLock());
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Acquires a PostgreSQL transaction-scoped advisory lock when {@link EntityManager} is active,
     * then searches for an existing active, non-deleted document owned by {@code clerkUserId} with
     * matching {@code sha256Hash} whose permanent S3 object still exists.
     */
    public Optional<String> findReusableStorageKeyInTransaction(
            String clerkUserId,
            UUID currentDocumentId,
            String sha256Hash
    ) {
        if (documentRepository == null
                || clerkUserId == null || clerkUserId.isBlank()
                || sha256Hash == null || sha256Hash.isBlank()) {
            return Optional.empty();
        }

        acquirePostgresAdvisoryLockIfAvailable(clerkUserId, sha256Hash);

        List<WorkspaceDocument> candidates;
        try {
            candidates = documentRepository.findAndLockReusableByClerkUserIdAndSha256Hash(
                    clerkUserId, sha256Hash, REUSABLE_STATUSES
            );
        } catch (Exception e) {
            log.warn("SHA-256 deduplication lookup failed for user={} (continuing normal upload): {}",
                    clerkUserId, e.getMessage());
            return Optional.empty();
        }

        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }

        for (WorkspaceDocument candidate : candidates) {
            if (candidate == null || candidate.getDocumentId() == null) {
                continue;
            }
            if (candidate.getDocumentId().equals(currentDocumentId)) {
                continue;
            }
            if (!clerkUserId.equals(candidate.getClerkUserId())) {
                continue;
            }
            if (candidate.getDeletedAt() != null
                    || candidate.isStorageDeletePending()
                    || candidate.getIngestionStatus() == IngestionStatus.DELETED) {
                continue;
            }
            String candidateKey = candidate.getStorageObjectKey();
            if (candidateKey == null || candidateKey.isBlank()) {
                continue;
            }
            if (storageObjectExistsSafely(candidateKey)) {
                return Optional.of(candidateKey);
            }
        }
        return Optional.empty();
    }

    /**
     * Deletes a newly promoted duplicate permanent S3 object after a prior S3 key was reused.
     */
    public void deleteDuplicatePromotedObjectQuietly(String duplicateKey, String reusedKey) {
        if (storagePort == null || !storagePort.isConfigured()
                || duplicateKey == null || duplicateKey.isBlank()
                || duplicateKey.equals(reusedKey)) {
            return;
        }
        try {
            storagePort.deleteObject(duplicateKey);
            log.info("Deleted duplicate permanent S3 object '{}' after reusing '{}'", duplicateKey, reusedKey);
        } catch (StorageObjectNotFoundException ignored) {
            // Already absent
        } catch (Exception e) {
            log.warn("Failed to delete duplicate permanent S3 object '{}' (reused '{}'): {}",
                    duplicateKey, reusedKey, e.getMessage());
        }
    }

    private boolean storageObjectExistsSafely(String storageKey) {
        if (storagePort == null || !storagePort.isConfigured()) {
            return false;
        }
        try {
            return storagePort.exists(storageKey);
        } catch (Exception e) {
            log.warn("Failed to verify existence of candidate S3 object '{}' during deduplication: {}",
                    storageKey, e.getMessage());
            return false;
        }
    }

    private void acquirePostgresAdvisoryLockIfAvailable(String clerkUserId, String sha256Hash) {
        if (entityManager == null) {
            return;
        }
        try {
            entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(hashtext(:lockKey))")
                    .setParameter("lockKey", clerkUserId + ":" + sha256Hash)
                    .getSingleResult();
        } catch (Exception e) {
            // Non-PostgreSQL / unit test EntityManager: striped ReentrantLock still guards in-JVM concurrency
            log.debug("Advisory lock skipped: {}", e.getMessage());
        }
    }
}
