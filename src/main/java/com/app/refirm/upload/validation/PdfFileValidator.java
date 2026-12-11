package com.app.refirm.upload.validation;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Validates PDF structural integrity using trailer inspection and PDFBox parsing.
 * Rejects truncated, corrupted, unreadable, and password-protected/encrypted PDFs.
 */
@Component
@Order(30)
public class PdfFileValidator implements FileValidator {

    private static final Logger log = LoggerFactory.getLogger(PdfFileValidator.class);
    private static final int PDF_EOF_TAIL_SCAN_BYTES = 4096;

    @Override
    public ValidationResult validate(UploadedObjectContext context) {
        if (!"pdf".equals(ContentTypeMagicBytesValidator.extractExtension(context.claimedFilename()))) {
            return ValidationResult.ok();
        }

        byte[] bytes = context.bytes();
        if (!hasEofTrailer(bytes)) {
            return ValidationResult.reject(
                    ValidationErrorCode.CORRUPTED_FILE,
                    "PDF file appears truncated or corrupted (missing %%EOF trailer)."
            );
        }

        try (PDDocument doc = PDDocument.load(new ByteArrayInputStream(bytes))) {
            if (doc.getNumberOfPages() <= 0) {
                return ValidationResult.reject(
                        ValidationErrorCode.CORRUPTED_FILE,
                        "PDF document contains no readable pages."
                );
            }
            return ValidationResult.ok();
        } catch (InvalidPasswordException e) {
            log.debug("Rejected password-protected PDF for stagingKey={}", context.stagingKey());
            return ValidationResult.reject(
                    ValidationErrorCode.PASSWORD_PROTECTED_FILE,
                    "PDF is password-protected or encrypted; please upload an unlocked PDF."
            );
        } catch (IOException e) {
            log.debug("Rejected corrupted PDF for stagingKey={}: {}", context.stagingKey(), e.getMessage());
            return ValidationResult.reject(
                    ValidationErrorCode.CORRUPTED_FILE,
                    "PDF structure is corrupted or unreadable."
            );
        } catch (Exception e) {
            log.debug("Rejected unreadable PDF for stagingKey={}: {}", context.stagingKey(), e.getClass().getSimpleName());
            return ValidationResult.reject(
                    ValidationErrorCode.UNREADABLE_FILE,
                    "PDF document could not be read safely."
            );
        }
    }

    private static boolean hasEofTrailer(byte[] bytes) {
        int tailLen = Math.min(bytes.length, PDF_EOF_TAIL_SCAN_BYTES);
        int offset = bytes.length - tailLen;
        String tail = new String(bytes, offset, tailLen, StandardCharsets.ISO_8859_1);
        return tail.contains("%%EOF");
    }
}
