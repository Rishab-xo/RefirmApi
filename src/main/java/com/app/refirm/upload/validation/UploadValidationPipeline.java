package com.app.refirm.upload.validation;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Executes ordered {@link FileValidator} stages and short-circuits on the first rejection.
 */
@Component
public class UploadValidationPipeline {

    private final List<FileValidator> validators;

    public UploadValidationPipeline(List<FileValidator> validators) {
        this.validators = validators != null ? List.copyOf(validators) : List.of();
    }

    public ValidationResult validate(UploadedObjectContext context) {
        for (FileValidator validator : validators) {
            ValidationResult result = validator.validate(context);
            if (!result.valid()) {
                return result;
            }
        }
        return ValidationResult.ok();
    }
}
