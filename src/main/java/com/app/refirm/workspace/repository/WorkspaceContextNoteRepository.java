package com.app.refirm.workspace.repository;

import com.app.refirm.workspace.entity.WorkspaceContextNote;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkspaceContextNoteRepository extends JpaRepository<WorkspaceContextNote, UUID> {

    List<WorkspaceContextNote> findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(UUID workspaceId, String clerkUserId);

    Optional<WorkspaceContextNote> findByNoteIdAndWorkspaceIdAndClerkUserId(UUID noteId, UUID workspaceId, String clerkUserId);

    long countByWorkspaceIdAndClerkUserId(UUID workspaceId, String clerkUserId);

    void deleteByWorkspaceIdAndClerkUserId(UUID workspaceId, String clerkUserId);
}
