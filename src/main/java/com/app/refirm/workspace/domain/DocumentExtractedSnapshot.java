package com.app.refirm.workspace.domain;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Collections;
import java.util.Map;

/**
 * Immutable snapshot of structured facts and per-field page provenance captured during ingestion.
 * Stored on {@code workspace_documents.extracted_facts_snapshot} so SHA-256 duplicate cache hits
 * run clean Two-Lane Reconciliation without reading raw {@code okfManifest.keyEntities()}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DocumentExtractedSnapshot(
        ExtractedFacts extractedFacts,
        ExtractedFactsDTO ruleEvaluationFacts,
        Map<String, Integer> fieldSourcePages,
        Map<String, String> fieldExcerpts
) {
    public DocumentExtractedSnapshot {
        fieldSourcePages = fieldSourcePages != null ? Collections.unmodifiableMap(fieldSourcePages) : Collections.emptyMap();
        fieldExcerpts = fieldExcerpts != null ? Collections.unmodifiableMap(fieldExcerpts) : Collections.emptyMap();
    }

    public DocumentExtractedSnapshot(ExtractedFacts extractedFacts, ExtractedFactsDTO ruleEvaluationFacts) {
        this(extractedFacts, ruleEvaluationFacts, Collections.emptyMap(), Collections.emptyMap());
    }
}
