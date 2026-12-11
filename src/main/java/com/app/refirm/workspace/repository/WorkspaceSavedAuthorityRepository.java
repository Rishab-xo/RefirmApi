package com.app.refirm.workspace.repository;

import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkspaceSavedAuthorityRepository extends JpaRepository<WorkspaceSavedAuthority, UUID> {

    List<WorkspaceSavedAuthority> findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(UUID workspaceId, String clerkUserId);

    Optional<WorkspaceSavedAuthority> findByWorkspaceIdAndAuthorityIdAndClerkUserId(UUID workspaceId, String authorityId, String clerkUserId);

    boolean existsByWorkspaceIdAndAuthorityIdAndClerkUserId(UUID workspaceId, String authorityId, String clerkUserId);

    long countByWorkspaceIdAndClerkUserId(UUID workspaceId, String clerkUserId);

    /**
     * Race-safe idempotent pin: relies on the existing unique index (workspace_id, authority_id) so concurrent
     * pins of the same authority never raise a unique violation that would mark the transaction rollback-only.
     *
     * @return 1 when inserted, 0 when the authority was already pinned
     */
    @Modifying
    @Query(value = """
            INSERT INTO workspace_saved_authorities
                (id, workspace_id, clerk_user_id, authority_id, case_title, primary_citation, created_at)
            VALUES (:id, :workspaceId, :clerkUserId, :authorityId, :caseTitle, :primaryCitation, :createdAt)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId,
            @Param("authorityId") String authorityId,
            @Param("caseTitle") String caseTitle,
            @Param("primaryCitation") String primaryCitation,
            @Param("createdAt") Instant createdAt
    );

    @Modifying
    @Query("DELETE FROM WorkspaceSavedAuthority a WHERE a.workspaceId = :workspaceId AND a.clerkUserId = :clerkUserId")
    void deleteByWorkspaceIdAndClerkUserId(@Param("workspaceId") UUID workspaceId, @Param("clerkUserId") String clerkUserId);
}
