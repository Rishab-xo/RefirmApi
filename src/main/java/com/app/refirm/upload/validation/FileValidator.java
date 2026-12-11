package com.app.refirm.upload.validation;

/**
 * Modular validation stage for staged uploaded files prior to permanent S3 promotion.
 */
public interface FileValidator {

    ValidationResult validate(UploadedObjectContext context);
}
