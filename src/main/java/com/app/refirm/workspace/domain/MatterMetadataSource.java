package com.app.refirm.workspace.domain;

/**
 * Tracks the authoritative origin of structured case metadata on a LegalWorkspace.
 */
public enum MatterMetadataSource {
    MANUAL,
    PDF_EXTRACTED,
    PORTAL_SYNC
}
