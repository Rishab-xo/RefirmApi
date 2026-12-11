package com.app.refirm.upload.validation;

import com.app.refirm.upload.policy.UploadPolicy;
import com.app.refirm.workspace.service.DocumentUploadPolicy;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

/**
 * Validates basic invariants on the actual S3 object: non-empty bytes, size ceiling,
 * expected vs actual size match, and policy-supported extension/MIME alignment.
 */
@Component
@Order(10)
public class BasicFileValidator implements FileValidator {

    private final UploadPolicy uploadPolicy;

    public BasicFileValidator(UploadPolicy uploadPolicy) {
        this.uploadPolicy = uploadPolicy;
    }

    @Override
    public ValidationResult validate(UploadedObjectContext context) {
        byte[] bytes = context.bytes();
        if (context.actualContentLength() <= 0L || bytes == null || bytes.length == 0) {
            return ValidationResult.reject(ValidationErrorCode.EMPTY_FILE, "Uploaded file is empty (0 bytes).");
        }

        long maxBytes = uploadPolicy.maxFileSizeBytes();
        if (context.actualContentLength() > maxBytes || bytes.length > maxBytes) {
            return ValidationResult.reject(
                    ValidationErrorCode.FILE_TOO_LARGE,
                    "Uploaded file exceeds maximum allowed size of " + maxBytes + " bytes."
            );
        }

        if (context.expectedContentLength() > 0L
                && (context.actualContentLength() != context.expectedContentLength()
                || bytes.length != context.expectedContentLength())) {
            return ValidationResult.reject(
                    ValidationErrorCode.SIZE_MISMATCH,
                    "Uploaded object size does not match expected upload size."
            );
        }

        DocumentUploadPolicy.ValidatedMetadata validated;
        try {
            validated = uploadPolicy.validateInitiation(
                    context.claimedFilename(),
                    context.claimedContentType(),
                    context.actualContentLength()
            );
        } catch (ResponseStatusException e) {
            String reason = e.getReason() != null ? e.getReason() : "Unsupported file type.";
            if (reason.toLowerCase(Locale.ROOT).contains("mimetype")) {
                return ValidationResult.reject(ValidationErrorCode.CONTENT_TYPE_MISMATCH, reason);
            }
            return ValidationResult.reject(ValidationErrorCode.UNSUPPORTED_FILE_TYPE, reason);
        }

        String actualMime = DocumentUploadPolicy.normalizeMimeType(context.actualContentType());
        if (actualMime != null
                && !"application/octet-stream".equals(actualMime)
                && !actualMime.equals(validated.mimeType())) {
            return ValidationResult.reject(
                    ValidationErrorCode.CONTENT_TYPE_MISMATCH,
                    "Uploaded object Content-Type does not match expected file type."
            );
        }

        return ValidationResult.ok();
    }
}
