package com.app.refirm.upload.exception;

import com.app.refirm.upload.validation.ValidationErrorCode;

/**
 * Thrown when a staged upload fails structural, signature, or policy validation
 * and is rejected before promotion to permanent S3.
 */
public class UploadValidationException extends RuntimeException {

    private final ValidationErrorCode errorCode;

    public UploadValidationException(ValidationErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ValidationErrorCode getErrorCode() {
        return errorCode;
    }
}
