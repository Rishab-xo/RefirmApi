package com.app.refirm.upload.validation;

/**
 * Structured validation outcome for a staged upload object.
 */
public record ValidationResult(
        boolean valid,
        ValidationErrorCode errorCode,
        String message
) {
    public static ValidationResult ok() {
        return new ValidationResult(true, null, null);
    }

    public static ValidationResult reject(ValidationErrorCode errorCode, String message) {
        return new ValidationResult(false, errorCode, message);
    }
}
