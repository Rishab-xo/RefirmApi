package com.app.refirm.workspace.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.UUID;

/**
 * Document and page provenance attached to an extracted or confirmed fact in {@link CaseFactLedger}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FactProvenance(
        UUID documentId,
        String fileName,
        Integer pageNumber,
        String excerpt
) {
    public FactProvenance {
        pageNumber = (pageNumber != null && pageNumber >= 1) ? pageNumber : null;
    }
}
