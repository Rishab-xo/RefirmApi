package com.app.refirm.templates.domain;

import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Locale;

/**
 * Immutable master manifest defining a hybrid OKF statutory template.
 *
 * @param templateId                    Unique slug identifier (e.g., "consumer_legal_notice_deficiency")
 * @param title                         Official title of the statutory pleading or agreement
 * @param category                      Broad template grouping
 * @param primaryDomain                 Core substantive legal domain
 * @param targetPerspective             Party role this template serves
 * @param whenToUse                     Executive guidance on jurisdictional triggers
 * @param variantComparisonNote         Disambiguation against close alternative templates
 * @param youWillNeed                   Prerequisite documents and client evidence required before filing
 * @param legalBasis                    Governing statutory sections and judicial precedents
 * @param particulars                   Scalar fact slots requiring deterministic values
 * @param aiBlocks                      Isolated narrative sections synthesized by LLM
 * @param skeletonMarkdown              Complete statutory template containing {{FACT:key}} and {{AI_BLOCK:blockKey}}
 * @param stage                         Procedural/litigation stage represented by this template
 * @param triggerKeywords               Statutory or dispute trigger keywords matching case anomalies or titles
 * @param mandatoryStatutoryIngredients Averments and conditions precedent that MUST be checked and pleaded
 * @param annexurePrefix                Court-accurate annexure label prefix (e.g., "P-", "R-", "C-", defaults to "A-")
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TemplateManifest(
        String templateId,
        String title,
        TemplateCategory category,
        LegalDomain primaryDomain,
        PartyPerspective targetPerspective,
        String whenToUse,
        String variantComparisonNote,
        String youWillNeed,
        String legalBasis,
        List<TemplateParticular> particulars,
        List<TemplateAiBlockSpec> aiBlocks,
        String skeletonMarkdown,
        TemplateStage stage,
        List<String> triggerKeywords,
        List<String> mandatoryStatutoryIngredients,
        String annexurePrefix,
        String forumTier
) {
    public TemplateManifest {
        particulars = particulars != null ? List.copyOf(particulars) : List.of();
        aiBlocks = aiBlocks != null ? List.copyOf(aiBlocks) : List.of();
        triggerKeywords = triggerKeywords != null ? List.copyOf(triggerKeywords) : List.of();
        mandatoryStatutoryIngredients = mandatoryStatutoryIngredients != null ? List.copyOf(mandatoryStatutoryIngredients) : List.of();
        if (stage == null) {
            stage = inferStage(category);
        }
    }

    /**
     * Backward-compatible 16-parameter constructor preserving callers without forumTier.
     */
    public TemplateManifest(
            String templateId,
            String title,
            TemplateCategory category,
            LegalDomain primaryDomain,
            PartyPerspective targetPerspective,
            String whenToUse,
            String variantComparisonNote,
            String youWillNeed,
            String legalBasis,
            List<TemplateParticular> particulars,
            List<TemplateAiBlockSpec> aiBlocks,
            String skeletonMarkdown,
            TemplateStage stage,
            List<String> triggerKeywords,
            List<String> mandatoryStatutoryIngredients,
            String annexurePrefix
    ) {
        this(
                templateId, title, category, primaryDomain, targetPerspective,
                whenToUse, variantComparisonNote, youWillNeed, legalBasis,
                particulars, aiBlocks, skeletonMarkdown, stage, triggerKeywords,
                mandatoryStatutoryIngredients, annexurePrefix, null
        );
    }

    /**
     * Backward-compatible 15-parameter constructor preserving callers without annexurePrefix.
     */
    public TemplateManifest(
            String templateId,
            String title,
            TemplateCategory category,
            LegalDomain primaryDomain,
            PartyPerspective targetPerspective,
            String whenToUse,
            String variantComparisonNote,
            String youWillNeed,
            String legalBasis,
            List<TemplateParticular> particulars,
            List<TemplateAiBlockSpec> aiBlocks,
            String skeletonMarkdown,
            TemplateStage stage,
            List<String> triggerKeywords,
            List<String> mandatoryStatutoryIngredients
    ) {
        this(
                templateId,
                title,
                category,
                primaryDomain,
                targetPerspective,
                whenToUse,
                variantComparisonNote,
                youWillNeed,
                legalBasis,
                particulars,
                aiBlocks,
                skeletonMarkdown,
                stage,
                triggerKeywords,
                mandatoryStatutoryIngredients,
                null
        );
    }

    /**
     * Backward-compatible 12-parameter constructor preserving compatibility with Step 3 tests.
     */
    public TemplateManifest(
            String templateId,
            String title,
            TemplateCategory category,
            LegalDomain primaryDomain,
            PartyPerspective targetPerspective,
            String whenToUse,
            String variantComparisonNote,
            String youWillNeed,
            String legalBasis,
            List<TemplateParticular> particulars,
            List<TemplateAiBlockSpec> aiBlocks,
            String skeletonMarkdown
    ) {
        this(
                templateId,
                title,
                category,
                primaryDomain,
                targetPerspective,
                whenToUse,
                variantComparisonNote,
                youWillNeed,
                legalBasis,
                particulars,
                aiBlocks,
                skeletonMarkdown,
                inferStage(category),
                List.of(),
                List.of(),
                null
        );
    }

    /**
     * Returns configured annexure label prefix (e.g. "P-", "R-", "C-") defaulting cleanly to "A-".
     */
    public String effectiveAnnexurePrefix() {
        return (annexurePrefix != null && !annexurePrefix.isBlank()) ? annexurePrefix.trim() : "A-";
    }

    /**
     * Returns configured forum tier (`HIGH_COURT`, `DISTRICT_COMMERCIAL`, `MAGISTRATE_SESSIONS`,
     * `CONSUMER_COMMISSION`, `TRIBUNAL`, `TAX_APPELLATE`, `NON_COURT`), falling back cleanly by category/id.
     */
    public String effectiveForumTier() {
        if (forumTier != null && !forumTier.isBlank()) {
            return forumTier.trim();
        }
        if (annexurePrefix == null || annexurePrefix.isBlank()
                || category == TemplateCategory.NOTICES
                || category == TemplateCategory.AGREEMENTS_DEEDS
                || category == TemplateCategory.AFFIDAVITS_CERTIFICATES) {
            return "NON_COURT";
        }
        String tid = templateId != null ? templateId.toLowerCase(Locale.ROOT) : "";
        if (tid.contains("const_art226") || tid.contains("const_rejoinder")
                || tid.contains("bnss_sec528") || tid.contains("bnss_sec482") || tid.contains("bnss_sec483")) {
            return "HIGH_COURT";
        }
        if (tid.contains("consumer_")) return "CONSUMER_COMMISSION";
        if (tid.contains("tax_")) return "TAX_APPELLATE";
        if (tid.contains("bnss_sec480") || tid.contains("ni_act_")) return "MAGISTRATE_SESSIONS";
        if (tid.contains("env_ngt") || tid.contains("employment_labour")) return "TRIBUNAL";
        return "DISTRICT_COMMERCIAL";
    }

    /**
     * Infers the template stage deterministically from the template category.
     */
    public static TemplateStage inferStage(TemplateCategory category) {
        if (category == null) return TemplateStage.ORIGINAL_FILING;
        return switch (category) {
            case NOTICES -> TemplateStage.PRE_LITIGATION_NOTICE;
            case PLEADINGS_COMPLAINTS -> TemplateStage.ORIGINAL_FILING;
            case REPLIES_DEFENSE -> TemplateStage.DEFENSE_REPLY;
            case APPEALS -> TemplateStage.APPELLATE;
            case AFFIDAVITS_CERTIFICATES -> TemplateStage.EVIDENCE_AFFIDAVIT;
            case AGREEMENTS_DEEDS -> TemplateStage.TRANSACTIONAL_AGREEMENT;
        };
    }

    /**
     * Copy helper method to attach or replace external skeleton markdown.
     */
    public TemplateManifest withSkeletonMarkdown(String newSkeleton) {
        return new TemplateManifest(
                this.templateId,
                this.title,
                this.category,
                this.primaryDomain,
                this.targetPerspective,
                this.whenToUse,
                this.variantComparisonNote,
                this.youWillNeed,
                this.legalBasis,
                this.particulars,
                this.aiBlocks,
                newSkeleton,
                this.stage,
                this.triggerKeywords,
                this.mandatoryStatutoryIngredients,
                this.annexurePrefix,
                this.forumTier
        );
    }
}
