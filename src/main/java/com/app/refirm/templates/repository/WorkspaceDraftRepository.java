package com.app.refirm.templates.repository;

import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.entity.WorkspaceDraft;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkspaceDraftRepository extends JpaRepository<WorkspaceDraft, UUID> {

    List<WorkspaceDraft> findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(UUID workspaceId, String clerkUserId);

    Optional<WorkspaceDraft> findByDraftIdAndWorkspaceIdAndClerkUserId(UUID draftId, UUID workspaceId, String clerkUserId);

    Optional<WorkspaceDraft> findByDraftIdAndClerkUserId(UUID draftId, String clerkUserId);

    /** Scalar lookup that does NOT attach the draft entity, so a later FOR UPDATE read is never served stale state. */
    @Query("SELECT d.workspaceId FROM WorkspaceDraft d WHERE d.draftId = :draftId AND d.clerkUserId = :clerkUserId")
    Optional<UUID> findWorkspaceIdByDraftIdAndClerkUserId(
            @Param("draftId") UUID draftId,
            @Param("clerkUserId") String clerkUserId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM WorkspaceDraft d WHERE d.draftId = :draftId AND d.clerkUserId = :clerkUserId")
    Optional<WorkspaceDraft> findByDraftIdAndClerkUserIdForUpdate(
            @Param("draftId") UUID draftId,
            @Param("clerkUserId") String clerkUserId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM WorkspaceDraft d WHERE d.draftId = :draftId AND d.workspaceId = :workspaceId AND d.clerkUserId = :clerkUserId")
    Optional<WorkspaceDraft> findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(
            @Param("draftId") UUID draftId,
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId
    );

    @Query("SELECT d FROM WorkspaceDraft d WHERE d.populationStatus = :status AND d.updatedAt < :cutoff")
    List<WorkspaceDraft> findStalePopulatingDraftsBefore(
            @Param("status") DraftPopulationStatus status,
            @Param("cutoff") Instant cutoff
    );

    default List<WorkspaceDraft> findStalePopulatingDraftsBefore(Instant cutoff) {
        return findStalePopulatingDraftsBefore(DraftPopulationStatus.POPULATING, cutoff);
    }

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE WorkspaceDraft d
            SET d.populationStatus = :failedStatus,
                d.populationError = :populationError,
                d.updatedAt = :now
            WHERE d.populationStatus = :staleStatus
              AND d.updatedAt < :cutoff
            """)
    int markStalePopulatingDraftsFailed(
            @Param("staleStatus") DraftPopulationStatus staleStatus,
            @Param("failedStatus") DraftPopulationStatus failedStatus,
            @Param("populationError") String populationError,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE WorkspaceDraft d
            SET d.populationStatus = :failedStatus,
                d.populationError = :populationError,
                d.updatedAt = :now
            WHERE d.populationStatus = :staleStatus
              AND d.updatedAt < :cutoff
              AND d.draftId NOT IN :excludedDraftIds
            """)
    int markStalePopulatingDraftsFailedExcludingIds(
            @Param("staleStatus") DraftPopulationStatus staleStatus,
            @Param("failedStatus") DraftPopulationStatus failedStatus,
            @Param("populationError") String populationError,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now,
            @Param("excludedDraftIds") java.util.Collection<UUID> excludedDraftIds
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE WorkspaceDraft d
            SET d.populationStatus = :failedStatus,
                d.populationError = :populationError,
                d.updatedAt = :now
            WHERE d.draftId = :draftId
              AND d.workspaceId = :workspaceId
              AND d.clerkUserId = :clerkUserId
              AND d.populationStatus = :staleStatus
              AND d.updatedAt < :cutoff
            """)
    int markStalePopulatingDraftFailed(
            @Param("draftId") UUID draftId,
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId,
            @Param("staleStatus") DraftPopulationStatus staleStatus,
            @Param("failedStatus") DraftPopulationStatus failedStatus,
            @Param("populationError") String populationError,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now
    );

    @Modifying
    @Query("DELETE FROM WorkspaceDraft d WHERE d.workspaceId = :workspaceId AND d.clerkUserId = :clerkUserId")
    void deleteByWorkspaceIdAndClerkUserId(@Param("workspaceId") UUID workspaceId, @Param("clerkUserId") String clerkUserId);
}
