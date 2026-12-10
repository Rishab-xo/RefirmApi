package com.app.refirm.workspace.domain;

/**
 * Processing status for page-level OCR, markdown conversion, and OKF manifest extraction.
 */
public enum IngestionStatus {
    UPLOADING,
    PENDING,
    PROCESSING,
    READY,
    READY_WITH_WARNINGS,
    FAILED,
    FAILED_LOW_QUALITY,
    FAILED_EMPTY_FILE,
    FAILED_PASSWORD_PROTECTED,
    FAILED_CORRUPTED,
    FAILED_UNSUPPORTED_FORMAT,
    DELETED;

    /**
     * Returns true when the document passed ingestion quality gates and is usable
     * for retrieval, assistant Q&A, cache cloning, and precedent lookup.
     */
    public boolean isUsable() {
        return this == READY || this == READY_WITH_WARNINGS;
    }
}
