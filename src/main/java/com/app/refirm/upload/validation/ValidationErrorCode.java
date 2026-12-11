package com.app.refirm.upload.validation;

/**
 * Structured validation failure codes for staged file verification prior to S3 promotion.
 */
public enum ValidationErrorCode {
    EMPTY_FILE,
    FILE_TOO_LARGE,
    SIZE_MISMATCH,
    CONTENT_TYPE_MISMATCH,
    INVALID_FILE_SIGNATURE,
    UNSUPPORTED_FILE_TYPE,
    CORRUPTED_FILE,
    ENCRYPTED_FILE,
    PASSWORD_PROTECTED_FILE,
    UNREADABLE_FILE,
    MALFORMED_FILE
}
