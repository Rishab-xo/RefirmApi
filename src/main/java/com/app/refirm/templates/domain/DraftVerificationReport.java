package com.app.refirm.templates.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/**
 * Aggregated deterministic + firewall verification snapshot stored on a draft.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftVerificationReport(
        int unverifiedCitationsStripped,
        List<String> strippedCitations,
        int unverifiedDocumentsFlagged,
        List<String> flaggedDocuments,
        List<String> citedAuthorityIds,
        List<String> negativeTreatmentAlerts,
        Instant verifiedAt
) {
    public DraftVerificationReport {
        strippedCitations = strippedCitations != null ? Collections.unmodifiableList(strippedCitations) : Collections.emptyList();
        flaggedDocuments = flaggedDocuments != null ? Collections.unmodifiableList(flaggedDocuments) : Collections.emptyList();
        citedAuthorityIds = citedAuthorityIds != null ? Collections.unmodifiableList(citedAuthorityIds) : Collections.emptyList();
        negativeTreatmentAlerts = negativeTreatmentAlerts != null ? Collections.unmodifiableList(negativeTreatmentAlerts) : Collections.emptyList();
    }

    public static DraftVerificationReport empty() {
        return new DraftVerificationReport(0, List.of(), 0, List.of(), List.of(), List.of(), Instant.now());
    }
}
