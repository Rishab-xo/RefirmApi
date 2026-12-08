package com.app.refirm.workspace.controller.dto;

import com.app.refirm.templates.domain.TemplateRecommendation;
import com.app.refirm.workspace.domain.MatterEntryPath;
import com.app.refirm.workspace.domain.MatterOutputGoal;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

public record CaseReadinessResponse(
        UUID workspaceId,
        String readinessLevel,
        int readinessScore,
        MatterEntryPath entryPath,
        MatterOutputGoal outputGoal,
        int documentsCount,
        int readyDocumentsCount,
        int processingDocumentsCount,
        int confirmedFactsCount,
        long pendingProposalsCount,
        long contextNotesCount,
        long pinnedAuthoritiesCount,
        List<TemplateRecommendation> recommendedTemplates,
        List<MissingParticularItem> missingParticulars,
        List<String> warnings
) {
    public CaseReadinessResponse {
        recommendedTemplates = recommendedTemplates != null ? Collections.unmodifiableList(recommendedTemplates) : Collections.emptyList();
        missingParticulars = missingParticulars != null ? Collections.unmodifiableList(missingParticulars) : Collections.emptyList();
        warnings = warnings != null ? Collections.unmodifiableList(warnings) : Collections.emptyList();
    }

    public record MissingParticularItem(
            String templateId,
            String key,
            String label,
            String sectionGroup,
            boolean required
    ) {}
}
