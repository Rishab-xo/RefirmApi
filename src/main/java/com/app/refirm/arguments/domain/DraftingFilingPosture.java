package com.app.refirm.arguments.domain;

/**
 * Typed filing posture used to filter Priority 2 precedents by supporting party alignment
 * during court instrument drafting without brittle string matching.
 */
public enum DraftingFilingPosture {
    MOVING,
    DEFENSE,
    NEUTRAL,
    TRANSACTIONAL
}
