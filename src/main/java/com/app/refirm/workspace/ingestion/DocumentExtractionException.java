package com.app.refirm.workspace.ingestion;

import com.app.refirm.workspace.domain.IngestionStatus;

/**
 * Typed domain exception thrown when document intake or structural parsing fails
 * deterministically (e.g., 0-byte upload, password-protected PDF, truncated/corrupted PDF,
 * or unsupported binary format), enabling structured {@link IngestionStatus} persistence.
 */
public class DocumentExtractionException extends RuntimeException {

    private final IngestionStatus failureStatus;

    public DocumentExtractionException(IngestionStatus failureStatus, String message) {
        super(message);
        this.failureStatus = failureStatus != null ? failureStatus : IngestionStatus.FAILED_CORRUPTED;
    }

    public DocumentExtractionException(IngestionStatus failureStatus, String message, Throwable cause) {
        super(message, cause);
        this.failureStatus = failureStatus != null ? failureStatus : IngestionStatus.FAILED_CORRUPTED;
    }

    public IngestionStatus getFailureStatus() {
        return failureStatus;
    }
}
