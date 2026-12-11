package com.app.refirm.upload.validation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Validates OOXML ({@code .docx}, {@code .xlsx}, {@code .pptx}) archives for structural integrity,
 * required format-specific root entry, and bounded ZIP expansion limits so arbitrary ZIP/APK
 * archives cannot masquerade as Office documents.
 */
@Component
@Order(40)
public class DocxFileValidator implements FileValidator {

    private static final Logger log = LoggerFactory.getLogger(DocxFileValidator.class);
    private static final int MAX_ZIP_ENTRIES = 2_000;
    private static final long MAX_UNCOMPRESSED_BYTES = 200L * 1024L * 1024L;
    private static final Map<String, String> REQUIRED_ENTRY_BY_EXT = Map.of(
            "docx", "word/document.xml",
            "xlsx", "xl/workbook.xml",
            "pptx", "ppt/presentation.xml"
    );

    @Override
    public ValidationResult validate(UploadedObjectContext context) {
        String ext = ContentTypeMagicBytesValidator.extractExtension(context.claimedFilename());
        String requiredEntry = REQUIRED_ENTRY_BY_EXT.get(ext);
        if (requiredEntry == null) {
            return ValidationResult.ok();
        }

        boolean foundRequiredEntry = false;
        int entryCount = 0;
        long totalUncompressed = 0L;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(context.bytes()))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRIES) {
                    return ValidationResult.reject(
                            ValidationErrorCode.MALFORMED_FILE,
                            "OOXML archive exceeds maximum permitted ZIP entries."
                    );
                }
                if (requiredEntry.equalsIgnoreCase(entry.getName())) {
                    foundRequiredEntry = true;
                }
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalUncompressed += read;
                    if (totalUncompressed > MAX_UNCOMPRESSED_BYTES) {
                        return ValidationResult.reject(
                                ValidationErrorCode.MALFORMED_FILE,
                                "OOXML archive exceeds maximum uncompressed size limit."
                        );
                    }
                }
            }
        } catch (ZipException e) {
            log.debug("Rejected malformed OOXML archive for stagingKey={}: {}", context.stagingKey(), e.getMessage());
            return ValidationResult.reject(
                    ValidationErrorCode.CORRUPTED_FILE,
                    "Office archive is corrupted or malformed."
            );
        } catch (IOException e) {
            log.debug("Rejected unreadable OOXML archive for stagingKey={}: {}", context.stagingKey(), e.getMessage());
            return ValidationResult.reject(
                    ValidationErrorCode.UNREADABLE_FILE,
                    "Office archive could not be read."
            );
        }

        if (!foundRequiredEntry) {
            return ValidationResult.reject(
                    ValidationErrorCode.MALFORMED_FILE,
                    "Office archive is missing required " + requiredEntry + "."
            );
        }

        return ValidationResult.ok();
    }
}
