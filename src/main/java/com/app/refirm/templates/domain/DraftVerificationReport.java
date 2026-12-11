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
        List<String> unverifiedAuthoritiesFlagged,
        String strategyPlan,
        List<String> readyToWeaveAuthorityIds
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
        strategyPlan = (strategyPlan != null && !strategyPlan.isBlank()) ? strategyPlan.trim() : null;
        readyToWeaveAuthorityIds = readyToWeaveAuthorityIds != null ? Collections.unmodifiableList(readyToWeaveAuthorityIds) : Collections.emptyList();
    }

    /** Launch-hardening backward-compatible 10-arg constructor (no readyToWeaveAuthorityIds). */
    public DraftVerificationReport(
            int unverifiedCitationsStripped,
            List<String> strippedCitations,
            int unverifiedDocumentsFlagged,
            List<String> flaggedDocuments,
            List<String> citedAuthorityIds,
            List<String> negativeTreatmentAlerts,
            Instant verifiedAt,
            List<String> incompleteSections,
            List<String> unverifiedAuthoritiesFlagged,
            String strategyPlan
    ) {
        this(unverifiedCitationsStripped, strippedCitations, unverifiedDocumentsFlagged, flaggedDocuments,
                citedAuthorityIds, negativeTreatmentAlerts, verifiedAt, incompleteSections, unverifiedAuthoritiesFlagged, strategyPlan, List.of());
    }

    /** Gate A backward-compatible 9-arg constructor (no strategyPlan). */
    public DraftVerificationReport(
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
        this(unverifiedCitationsStripped, strippedCitations, unverifiedDocumentsFlagged, flaggedDocuments,
                citedAuthorityIds, negativeTreatmentAlerts, verifiedAt, incompleteSections, unverifiedAuthoritiesFlagged, null, List.of());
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
                citedAuthorityIds, negativeTreatmentAlerts, verifiedAt, incompleteSections, List.of(), null, List.of());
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
                citedAuthorityIds, negativeTreatmentAlerts, verifiedAt, List.of(), List.of(), null, List.of());
    }

    public static DraftVerificationReport empty() {
        return new DraftVerificationReport(0, List.of(), 0, List.of(), List.of(), List.of(), Instant.now(), List.of(), List.of(), null, List.of());
    }
}
