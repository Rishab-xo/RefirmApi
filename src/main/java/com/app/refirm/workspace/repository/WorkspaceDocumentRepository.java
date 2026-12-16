package com.app.refirm.workspace.repository;

import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkspaceDocumentRepository extends JpaRepository<WorkspaceDocument, UUID> {

    interface OrderUpload {
        UUID getDocumentId();
        UUID getWorkspaceId();
        String getFileName();
        Instant getCreatedAt();
    }
    List<OrderUpload> findByClerkUserIdAndDocumentTypeOrderByCreatedAtDesc(
            String clerkUserId, com.app.refirm.workspace.domain.DocumentType documentType);

    @Query("SELECT d FROM WorkspaceDocument d WHERE d.ingestionStatus = :status AND COALESCE(d.updatedAt, d.createdAt) < :cutoff")
    List<WorkspaceDocument> findStaleDocumentsByStatusBefore(
            @Param("status") IngestionStatus status,
            @Param("cutoff") Instant cutoff
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE WorkspaceDocument d
            SET d.ingestionStatus = :failedStatus,
                d.failureReason = :failureReason,
                d.updatedAt = :now
            WHERE d.ingestionStatus = :staleStatus
              AND COALESCE(d.updatedAt, d.createdAt) < :cutoff
              AND d.deletedAt IS NULL
            """)
    int markStaleDocumentsFailed(
            @Param("staleStatus") IngestionStatus staleStatus,
            @Param("failedStatus") IngestionStatus failedStatus,
            @Param("failureReason") String failureReason,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE WorkspaceDocument d
            SET d.ingestionStatus = :failedStatus,
                d.failureReason = :failureReason,
                d.updatedAt = :now
            WHERE d.ingestionStatus = :staleStatus
              AND COALESCE(d.updatedAt, d.createdAt) < :cutoff
              AND d.deletedAt IS NULL
              AND d.documentId NOT IN :excludedDocumentIds
            """)
    int markStaleDocumentsFailedExcludingIds(
            @Param("staleStatus") IngestionStatus staleStatus,
            @Param("failedStatus") IngestionStatus failedStatus,
            @Param("failureReason") String failureReason,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now,
            @Param("excludedDocumentIds") Collection<UUID> excludedDocumentIds
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE WorkspaceDocument d
            SET d.ingestionStatus = :failedStatus,
                d.failureReason = :failureReason,
                d.updatedAt = :now
            WHERE d.documentId IN :documentIds
              AND d.clerkUserId = :clerkUserId
              AND d.ingestionStatus = :staleStatus
              AND COALESCE(d.updatedAt, d.createdAt) < :cutoff
              AND d.deletedAt IS NULL
            """)
    int markStaleDocumentsFailedByIdsAndUser(
            @Param("documentIds") Collection<UUID> documentIds,
            @Param("clerkUserId") String clerkUserId,
            @Param("staleStatus") IngestionStatus staleStatus,
            @Param("failedStatus") IngestionStatus failedStatus,
            @Param("failureReason") String failureReason,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now
    );

    @Query("""
            SELECT d FROM WorkspaceDocument d
            WHERE d.workspaceId = :workspaceId
              AND d.clerkUserId = :clerkUserId
              AND d.includedInCaseContext = true
              AND d.deletedAt IS NULL
              AND d.ingestionStatus <> com.app.refirm.workspace.domain.IngestionStatus.DELETED
            ORDER BY d.createdAt ASC
            """)
    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId
    );

    Optional<WorkspaceDocument> findByDocumentIdAndWorkspaceIdAndClerkUserId(
            UUID documentId,
            UUID workspaceId,
            String clerkUserId
    );

    Optional<WorkspaceDocument> findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
            UUID workspaceId,
            String clerkUserId,
            String sha256Hash,
            IngestionStatus status
    );

    Optional<WorkspaceDocument> findFirstByClerkUserIdAndSha256HashAndIngestionStatusOrderByCreatedAtDesc(
            String clerkUserId,
            String sha256Hash,
            IngestionStatus status
    );

    Optional<WorkspaceDocument> findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
            UUID workspaceId,
            String clerkUserId,
            String sha256Hash,
            Collection<IngestionStatus> statuses
    );

    Optional<WorkspaceDocument> findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
            String clerkUserId,
            String sha256Hash,
            Collection<IngestionStatus> statuses
    );

    boolean existsByStorageObjectKeyAndDocumentIdNot(String storageObjectKey, UUID documentId);

    long countByStorageObjectKey(String storageObjectKey);

    @Query("""
            SELECT d FROM WorkspaceDocument d
            WHERE d.workspaceId = :workspaceId
              AND d.clerkUserId = :clerkUserId
              AND d.deletedAt IS NULL
              AND d.ingestionStatus <> com.app.refirm.workspace.domain.IngestionStatus.DELETED
            ORDER BY d.createdAt ASC
            """)
    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId
    );

    /**
     * Lifecycle/purge query: includes soft-deleted rows so full-workspace purge can collect all storage keys.
     */
    @Query("""
            SELECT d FROM WorkspaceDocument d
            WHERE d.workspaceId = :workspaceId
              AND d.clerkUserId = :clerkUserId
            ORDER BY d.createdAt ASC
            """)
    List<WorkspaceDocument> findAllByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId
    );

    long countByWorkspaceId(UUID workspaceId);

    @Query("""
            SELECT COUNT(d) FROM WorkspaceDocument d
            WHERE d.workspaceId = :workspaceId
              AND d.deletedAt IS NULL
              AND d.ingestionStatus <> com.app.refirm.workspace.domain.IngestionStatus.DELETED
            """)
    long countByWorkspaceIdAndDeletedAtIsNull(@Param("workspaceId") UUID workspaceId);

    @Modifying
    @Query("DELETE FROM WorkspaceDocument d WHERE d.workspaceId = :workspaceId AND d.clerkUserId = :clerkUserId")
    void deleteByWorkspaceIdAndClerkUserId(@Param("workspaceId") UUID workspaceId, @Param("clerkUserId") String clerkUserId);

    // ─── USER DOCUMENT LIFECYCLE & SOFT-DELETE QUERIES ───

    List<WorkspaceDocument> findByClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(String clerkUserId);

    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(
            UUID workspaceId,
            String clerkUserId
    );

    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(
            UUID workspaceId,
            String clerkUserId
    );

    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueAndDeletedAtIsNullOrderByCreatedAtAsc(
            UUID workspaceId,
            String clerkUserId
    );

    Optional<WorkspaceDocument> findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(
            UUID documentId,
            String clerkUserId
    );

    Optional<WorkspaceDocument> findByDocumentIdAndWorkspaceIdAndClerkUserIdAndDeletedAtIsNull(
            UUID documentId,
            UUID workspaceId,
            String clerkUserId
    );

    List<WorkspaceDocument> findByStorageDeletePendingTrueOrderByDeletedAtAsc();

    long countByStorageObjectKeyAndDeletedAtIsNull(String storageObjectKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM WorkspaceDocument d WHERE d.storageObjectKey = :storageObjectKey AND d.deletedAt IS NULL")
    List<WorkspaceDocument> lockActiveDocumentsByStorageObjectKey(@Param("storageObjectKey") String storageObjectKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT d FROM WorkspaceDocument d
            WHERE d.clerkUserId = :clerkUserId
              AND d.sha256Hash = :sha256Hash
              AND d.deletedAt IS NULL
              AND d.storageDeletePending = false
              AND d.ingestionStatus <> com.app.refirm.workspace.domain.IngestionStatus.DELETED
              AND d.ingestionStatus IN :usableStatuses
            ORDER BY d.createdAt ASC
            """)
    List<WorkspaceDocument> findAndLockReusableByClerkUserIdAndSha256Hash(
            @Param("clerkUserId") String clerkUserId,
            @Param("sha256Hash") String sha256Hash,
            @Param("usableStatuses") Collection<IngestionStatus> usableStatuses
    );
}
