package com.app.refirm.workspace.domain;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Canonical Case Fact Ledger representing the single source of truth for all dispute facts.
 * Tracks versioning, AI-extracted facts, rule-evaluation facts, lawyer-locked field safeguards,
 * and document/page provenance per field key.
 *
 * @param version             Incremental ledger revision (starts at 1)
 * @param extractedFacts      Structured entity, party, chronology & procedural graph
 * @param ruleEvaluationFacts Lightweight scalar facts used by the Specification Engine
 * @param lawyerLockedFields  Field names locked by the advocate to prevent AI regression
 * @param lastUpdatedAt       Timestamp of latest ledger modification
 * @param factProvenance      Document/page provenance per canonical field key
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CaseFactLedger(
        int version,
        ExtractedFacts extractedFacts,
        ExtractedFactsDTO ruleEvaluationFacts,
        Set<String> lawyerLockedFields,
        Instant lastUpdatedAt,
        Map<String, FactProvenance> factProvenance
) {
    public CaseFactLedger {
        version = version > 0 ? version : 1;
        lawyerLockedFields = lawyerLockedFields != null ? Collections.unmodifiableSet(lawyerLockedFields) : Collections.emptySet();
        lastUpdatedAt = lastUpdatedAt != null ? lastUpdatedAt : Instant.now();
        factProvenance = factProvenance != null ? Collections.unmodifiableMap(factProvenance) : Collections.emptyMap();
    }

    public CaseFactLedger(
            int version,
            ExtractedFacts extractedFacts,
            ExtractedFactsDTO ruleEvaluationFacts,
            Set<String> lawyerLockedFields,
            Instant lastUpdatedAt
    ) {
        this(version, extractedFacts, ruleEvaluationFacts, lawyerLockedFields, lastUpdatedAt, Collections.emptyMap());
    }

    public static CaseFactLedger empty() {
        return new CaseFactLedger(1, null, null, Collections.emptySet(), Instant.now(), Collections.emptyMap());
    }

    public static CaseFactLedger initial(ExtractedFacts facts, ExtractedFactsDTO ruleFacts) {
        return new CaseFactLedger(1, facts, ruleFacts, Collections.emptySet(), Instant.now(), Collections.emptyMap());
    }

    public static CaseFactLedger initial(
            ExtractedFacts facts,
            ExtractedFactsDTO ruleFacts,
            Map<String, FactProvenance> provenance
    ) {
        return new CaseFactLedger(1, facts, ruleFacts, Collections.emptySet(), Instant.now(), provenance);
    }

    /**
     * Checks if a specific fact field has been locked against AI overwrite by the advocate.
     *
     * @param fieldName The canonical field identifier (e.g. "claimant", "disputeAmount", "oppositeParties")
     * @return true if explicitly locked
     */
    public boolean isLocked(String fieldName) {
        return lawyerLockedFields != null && fieldName != null && lawyerLockedFields.contains(fieldName);
    }

    public FactProvenance provenanceFor(String fieldName) {
        return (factProvenance != null && fieldName != null) ? factProvenance.get(fieldName) : null;
    }
}
