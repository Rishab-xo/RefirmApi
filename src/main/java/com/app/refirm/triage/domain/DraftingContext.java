package com.app.refirm.triage.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable master context payload supplied to the final drafting stage.
 *
 * @param userNarrative         Client dispute narrative and factual background
 * @param facts                 Structured facts from Pass 1
 * @param statutePack           Pinned statutory provisions from retrieval
 * @param targetForum           Deterministically resolved jurisdiction and filing forum
 * @param assumptionCaveats     Caveats and unverified applicability assumptions from rules engine
 * @param limitationMonths      Statutory limitation period in months (if identified)
 * @param civilCourtsBarred     Whether civil court jurisdiction is barred under governing statute
 * @param evidenceRule          Statutory evidence rule (e.g. Section 63 BSA 2023 certificate)
 * @param counselAuthorityRatios Optional counsel-supplied custom authority ratio map keyed by authorityId
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftingContext(
        String userNarrative,
        ExtractedFacts facts,
        List<StatutePin> statutePack,
        ResolvedForum targetForum,
        List<String> assumptionCaveats,
        Integer limitationMonths,
        Boolean civilCourtsBarred,
        String evidenceRule,
        Map<String, String> counselAuthorityRatios
) {
    public DraftingContext {
        statutePack = statutePack != null ? List.copyOf(statutePack) : List.of();
        assumptionCaveats = assumptionCaveats != null ? List.copyOf(assumptionCaveats) : List.of();
        counselAuthorityRatios = counselAuthorityRatios != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(counselAuthorityRatios))
                : Collections.emptyMap();
        if (limitationMonths == null && facts != null && facts.domain() != null &&
                (facts.domain() == LegalDomain.CONSUMER_RIGHTS || facts.domain() == LegalDomain.CONSUMER)) {
            limitationMonths = 24; // 2 years under CPA 2019
        }
        if (evidenceRule == null) {
            evidenceRule = "Section 63 certificate under Bharatiya Sakshya Adhiniyam, 2023 (BSA)";
        }
    }

    public DraftingContext(
            String userNarrative,
            ExtractedFacts facts,
            List<StatutePin> statutePack,
            ResolvedForum targetForum,
            List<String> assumptionCaveats,
            Integer limitationMonths,
            Boolean civilCourtsBarred,
            String evidenceRule
    ) {
        this(userNarrative, facts, statutePack, targetForum, assumptionCaveats, limitationMonths, civilCourtsBarred, evidenceRule, Map.of());
    }

    public DraftingContext(String userNarrative, ExtractedFacts facts, List<StatutePin> statutePack, ResolvedForum targetForum) {
        this(userNarrative, facts, statutePack, targetForum, List.of(), null, null, null, Map.of());
    }

    public DraftingContext(String userNarrative, ExtractedFacts facts, List<StatutePin> statutePack, ResolvedForum targetForum, List<String> assumptionCaveats) {
        this(userNarrative, facts, statutePack, targetForum, assumptionCaveats, null, null, null, Map.of());
    }

    public DraftingContext(String userNarrative, ExtractedFacts facts, List<StatutePin> statutePack, ResolvedForum targetForum, List<String> assumptionCaveats, Integer limitationMonths, Boolean civilCourtsBarred) {
        this(userNarrative, facts, statutePack, targetForum, assumptionCaveats, limitationMonths, civilCourtsBarred, null, Map.of());
    }

    public DraftingContext withCounselAuthorityRatios(Map<String, String> updatedRatios) {
        return new DraftingContext(
                userNarrative, facts, statutePack, targetForum, assumptionCaveats,
                limitationMonths, civilCourtsBarred, evidenceRule, updatedRatios
        );
    }

    public String forumAnalysis() {
        if (targetForum == null) {
            return null;
        }
        if (targetForum.jurisdictionReason() != null && !targetForum.jurisdictionReason().isBlank()) {
            return targetForum.forumName() + " (" + targetForum.jurisdictionReason() + ")";
        }
        return targetForum.forumName();
    }
}

