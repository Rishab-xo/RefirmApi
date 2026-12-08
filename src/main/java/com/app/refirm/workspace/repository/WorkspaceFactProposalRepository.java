package com.app.refirm.workspace.repository;

import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.entity.WorkspaceFactProposal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkspaceFactProposalRepository extends JpaRepository<WorkspaceFactProposal, UUID> {

    List<WorkspaceFactProposal> findByWorkspaceIdAndClerkUserIdAndStatusOrderByCreatedAtDesc(
            UUID workspaceId,
            String clerkUserId,
            ProposalStatus status
    );

    List<WorkspaceFactProposal> findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(
            UUID workspaceId,
            String clerkUserId
    );

    Optional<WorkspaceFactProposal> findByProposalIdAndWorkspaceIdAndClerkUserId(
            UUID proposalId,
            UUID workspaceId,
            String clerkUserId
    );

    boolean existsByWorkspaceIdAndFieldKeyAndNormalizedFingerprintAndStatus(
            UUID workspaceId,
            String fieldKey,
            String normalizedFingerprint,
            ProposalStatus status
    );

    long countByWorkspaceIdAndClerkUserIdAndStatus(
            UUID workspaceId,
            String clerkUserId,
            ProposalStatus status
    );

    void deleteByWorkspaceIdAndClerkUserId(UUID workspaceId, String clerkUserId);
}
