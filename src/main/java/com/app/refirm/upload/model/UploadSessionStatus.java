package com.app.refirm.upload.model;

/**
 * Lifecycle states for a staged universal upload session.
 */
public enum UploadSessionStatus {
    INITIATED,
    VALIDATING,
    PROMOTED,
    REJECTED,
    FAILED,
    EXPIRED,
    CANCELLED
}
