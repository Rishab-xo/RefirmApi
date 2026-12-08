package com.app.refirm.templates.domain;

/**
 * Surgical AI editing commands executable on a single canonical {@link DocumentBlock}.
 */
public enum DraftBlockCommandType {
    STRENGTHEN,
    MAKE_PLAIN,
    ADD_DETAIL,
    ADD_PRECEDENT,
    DRAFT_SECTION
}
