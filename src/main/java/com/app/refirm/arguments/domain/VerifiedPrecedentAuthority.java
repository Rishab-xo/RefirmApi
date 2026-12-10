package com.app.refirm.arguments.domain;

import com.app.refirm.dashboard.service.MatterDashboardService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Immutable representation of a verified precedent authority derived from uploaded case judgments
 * or verified legal corpora.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record VerifiedPrecedentAuthority(
        String authorityId,
        String caseTitleAndCitation,
        List<String> propositionsSupported,
        String ratioSummary,
        String sourceType,
        String goodLawStatus,
        Integer priorityTier
) {
    public VerifiedPrecedentAuthority {
        authorityId = authorityId != null ? authorityId : "";
        caseTitleAndCitation = caseTitleAndCitation != null ? caseTitleAndCitation : "";
        propositionsSupported = propositionsSupported != null ? List.copyOf(propositionsSupported) : List.of();
        ratioSummary = ratioSummary != null ? ratioSummary : "";
        sourceType = sourceType != null ? sourceType : "VERIFIED_CORPUS";
        goodLawStatus = goodLawStatus != null
                ? MatterDashboardService.sanitizeTreatmentStatusForUi(goodLawStatus)
                : null;
    }

    public VerifiedPrecedentAuthority(
            String authorityId,
            String caseTitleAndCitation,
            List<String> propositionsSupported,
            String ratioSummary,
            String sourceType
    ) {
        this(authorityId, caseTitleAndCitation, propositionsSupported, ratioSummary, sourceType, null, null);
    }
}
