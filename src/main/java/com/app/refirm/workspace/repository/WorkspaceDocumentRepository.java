package com.app.refirm.workspace.repository;

import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import org.springframework.data.jpa.repository.JpaRepository;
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

    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
            UUID workspaceId,
            String clerkUserId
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

    List<WorkspaceDocument> findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(
            UUID workspaceId,
            String clerkUserId
    );

    long countByWorkspaceId(UUID workspaceId);

    @Modifying
    @Query("DELETE FROM WorkspaceDocument d WHERE d.workspaceId = :workspaceId AND d.clerkUserId = :clerkUserId")
    void deleteByWorkspaceIdAndClerkUserId(@Param("workspaceId") UUID workspaceId, @Param("clerkUserId") String clerkUserId);
}
