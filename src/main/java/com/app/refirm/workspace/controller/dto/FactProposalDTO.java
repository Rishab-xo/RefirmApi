package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.domain.ProposalType;
import com.app.refirm.workspace.entity.WorkspaceFactProposal;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record FactProposalDTO(
        UUID proposalId,
        UUID workspaceId,
        UUID sourceDocumentId,
        String sourceFileName,
        Integer sourcePage,
        String sourceExcerpt,
        String fieldKey,
        ProposalType proposalType,
        JsonNode currentValueJson,
        JsonNode proposedValueJson,
        String normalizedFingerprint,
        ProposalStatus status,
        Instant createdAt,
        Instant resolvedAt
) {
    public static FactProposalDTO from(WorkspaceFactProposal entity) {
        return new FactProposalDTO(
                entity.getProposalId(),
                entity.getWorkspaceId(),
                entity.getSourceDocumentId(),
                entity.getSourceFileName(),
                entity.getSourcePage(),
                entity.getSourceExcerpt(),
                entity.getFieldKey(),
                entity.getProposalType(),
                entity.getCurrentValueJson(),
                entity.getProposedValueJson(),
                entity.getNormalizedFingerprint(),
                entity.getStatus(),
                entity.getCreatedAt(),
                entity.getResolvedAt()
        );
    }
}
