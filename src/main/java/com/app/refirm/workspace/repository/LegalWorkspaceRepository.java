package com.app.refirm.workspace.repository;

import com.app.refirm.workspace.domain.WorkspaceMode;
import com.app.refirm.workspace.entity.LegalWorkspace;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LegalWorkspaceRepository extends JpaRepository<LegalWorkspace, UUID> {

    Optional<LegalWorkspace> findByWorkspaceIdAndClerkUserId(UUID workspaceId, String clerkUserId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM LegalWorkspace w WHERE w.workspaceId = :workspaceId AND w.clerkUserId = :clerkUserId")
    Optional<LegalWorkspace> findByWorkspaceIdAndClerkUserIdForUpdate(
            @Param("workspaceId") UUID workspaceId,
            @Param("clerkUserId") String clerkUserId
    );

    List<LegalWorkspace> findByClerkUserIdAndModeOrderByUpdatedAtDesc(String clerkUserId, WorkspaceMode mode);

    List<LegalWorkspace> findByClerkUserIdOrderByUpdatedAtDesc(String clerkUserId);

    List<LegalWorkspace> findByClerkUserIdAndTemporaryFalseOrderByUpdatedAtDesc(String clerkUserId);

    List<LegalWorkspace> findByClerkUserIdAndModeAndTemporaryFalseOrderByUpdatedAtDesc(String clerkUserId, WorkspaceMode mode);
}

