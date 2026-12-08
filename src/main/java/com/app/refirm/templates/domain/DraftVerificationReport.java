package com.app.refirm.templates.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/**
 * Aggregated deterministic + firewall verification snapshot stored on a draft.
 *
 * <p>{@code incompleteSections} lists AI sections the last population run did NOT update (model omitted them,
 * or the advocate locked / edited them mid-flight), so a {@code COMPLETED} draft never hides a stale or empty
 * section. Older stored reports without the field deserialize to an empty list.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DraftVerificationReport(
        int unverifiedCitationsStripped,
        List<String> strippedCitations,
        int unverifiedDocumentsFlagged,
        List<String> flaggedDocuments,
        List<String> citedAuthorityIds,
        List<String> negativeTreatmentAlerts,
        Instant verifiedAt,
        List<String> incompleteSections,
        List<String> unverifiedAuthoritiesFlagged
) {
    public DraftVerificationReport {
        strippedCitations = strippedCitations != null ? Collections.unmodifiableList(strippedCitations) : Collections.emptyList();
        flaggedDocuments = flaggedDocuments != null ? Collections.unmodifiableList(flaggedDocuments) : Collections.emptyList();
        citedAuthorityIds = citedAuthorityIds != null ? Collections.unmodifiableList(citedAuthorityIds) : Collections.emptyList();
        negativeTreatmentAlerts = negativeTreatmentAlerts != null ? Collections.unmodifiableList(negativeTreatmentAlerts) : Collections.emptyList();
        incompleteSections = incompleteSections != null ? Collections.unmodifiableList(incompleteSections) : Collections.emptyList();
        unverifiedAuthoritiesFlagged = unverifiedAuthoritiesFlagged != null
                ? Collections.unmodifiableList(unverifiedAuthoritiesFlagged)
                : Collections.emptyList();
    }

    /** M3 backward-compatible 8-arg constructor (no unverifiedAuthoritiesFlagged). */
    public DraftVerificationReport(
            int unverifiedCitationsStripped,
            List<String> strippedCitations,
            int unverifiedDocumentsFlagged,
            List<String> flaggedDocuments,
            List<String> citedAuthorityIds,
            List<String> negativeTreatmentAlerts,
            Instant verifiedAt,
            List<String> incompleteSections
    ) {
        this(unverifiedCitationsStripped, strippedCitations, unverifiedDocumentsFlagged, flaggedDocuments,
                citedAuthorityIds, negativeTreatmentAlerts, verifiedAt, incompleteSections, List.of());
    }

    /** Backward-compatible 7-arg constructor (no incomplete sections). */
    public DraftVerificationReport(
            int unverifiedCitationsStripped,
            List<String> strippedCitations,
            int unverifiedDocumentsFlagged,
            List<String> flaggedDocuments,
            List<String> citedAuthorityIds,
            List<String> negativeTreatmentAlerts,
            Instant verifiedAt
    ) {
        this(unverifiedCitationsStripped, strippedCitations, unverifiedDocumentsFlagged, flaggedDocuments,
                citedAuthorityIds, negativeTreatmentAlerts, verifiedAt, List.of(), List.of());
    }

    public static DraftVerificationReport empty() {
        return new DraftVerificationReport(0, List.of(), 0, List.of(), List.of(), List.of(), Instant.now(), List.of(), List.of());
    }
}
