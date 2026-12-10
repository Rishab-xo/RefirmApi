package com.app.refirm.triage.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.UUID;

/**
 * Structured chronology event extracted from a case record with optional document/page provenance.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChronologyEvent(
        String date,
        String event,
        UUID sourceDocumentId,
        String sourceFileName,
        Integer sourcePage
) {
    public ChronologyEvent {
        date = date != null ? date.trim() : null;
        event = event != null ? event.trim() : "";
        sourcePage = (sourcePage != null && sourcePage >= 1) ? sourcePage : null;
    }

    public ChronologyEvent(String date, String event) {
        this(date, event, null, null, null);
    }
}
