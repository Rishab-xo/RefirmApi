package com.app.refirm.templates.controller.dto;

import com.app.refirm.arguments.service.AuthorityFirewallSanitizer.FirewallAuditResult;
import com.app.refirm.templates.domain.DocumentBlock.BlockProvenanceRef;
import com.app.refirm.templates.domain.DraftBlockCommandType;

import java.util.Collections;
import java.util.List;

/**
 * Preview/apply response returned by POST .../blocks/{blockId}/command.
 */
public record BlockCommandResponse(
        String blockId,
        DraftBlockCommandType command,
        String originalContent,
        String proposedContent,
        String proposedSelection,
        boolean applied,
        boolean noVerifiedPrecedentsFound,
        String message,
        List<InsertedCitationDTO> insertedCitations,
        List<BlockProvenanceRef> provenanceRefs,
        FirewallAuditResult firewallAudit,
        WorkspaceDraftDTO updatedDraft
) {
    public BlockCommandResponse {
        insertedCitations = insertedCitations != null ? Collections.unmodifiableList(insertedCitations) : Collections.emptyList();
        provenanceRefs = provenanceRefs != null ? Collections.unmodifiableList(provenanceRefs) : Collections.emptyList();
    }

    public record InsertedCitationDTO(
            String authorityId,
            String caseTitle,
            String primaryCitation,
            Integer decisionYear,
            String goodLawStatus
    ) {}
}
