package com.app.refirm.upload.validation;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Verifies actual file magic bytes / UTF-8 structure against the claimed file extension,
 * rejecting spoofed extensions and dangerous/unsupported binary payloads.
 */
@Component
@Order(20)
public class ContentTypeMagicBytesValidator implements FileValidator {

    @Override
    public ValidationResult validate(UploadedObjectContext context) {
        byte[] b = context.bytes();
        String ext = extractExtension(context.claimedFilename());

        if (isDangerousOrUnsupportedBinary(b)) {
            return ValidationResult.reject(
                    ValidationErrorCode.INVALID_FILE_SIGNATURE,
                    "File signature does not match a supported document or image format."
            );
        }

        return switch (ext) {
            case "pdf" -> startsWithPdfMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid PDF signature.");
            case "jpg", "jpeg" -> startsWithJpegMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid JPEG signature.");
            case "png" -> startsWithPngMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid PNG signature.");
            case "webp" -> startsWithWebpMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid WEBP signature.");
            case "gif" -> startsWithGifMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid GIF signature.");
            case "tif", "tiff" -> startsWithTiffMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid TIFF signature.");
            case "docx", "xlsx", "pptx" -> startsWithZipMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid OOXML archive signature.");
            case "doc", "xls", "ppt" -> startsWithOle2Magic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid legacy Office document signature.");
            case "rtf" -> startsWithRtfMagic(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.INVALID_FILE_SIGNATURE,
                            "File does not have a valid RTF signature.");
            case "txt", "md", "csv", "json", "xml", "html" -> isValidUtf8Text(b)
                    ? ValidationResult.ok()
                    : ValidationResult.reject(ValidationErrorCode.MALFORMED_FILE,
                            "Text file contains invalid UTF-8 or binary control bytes.");
            default -> ValidationResult.reject(
                    ValidationErrorCode.UNSUPPORTED_FILE_TYPE,
                    "Unsupported file extension: ." + ext
            );
        };
    }

    static String extractExtension(String fileName) {
        if (fileName == null) {
            return "";
        }
        String trimmed = fileName.trim();
        int dot = trimmed.lastIndexOf('.');
        if (dot <= 0 || dot == trimmed.length() - 1) {
            return "";
        }
        return trimmed.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean startsWithPdfMagic(byte[] b) {
        return b.length >= 5
                && b[0] == 0x25 && b[1] == 0x50 && b[2] == 0x44 && b[3] == 0x46 && b[4] == 0x2D;
    }

    private static boolean startsWithJpegMagic(byte[] b) {
        return b.length >= 3
                && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    private static boolean startsWithPngMagic(byte[] b) {
        return b.length >= 8
                && (b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A;
    }

    private static boolean startsWithWebpMagic(byte[] b) {
        return b.length >= 12
                && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
    }

    private static boolean startsWithGifMagic(byte[] b) {
        return b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8';
    }

    private static boolean startsWithTiffMagic(byte[] b) {
        return b.length >= 4
                && ((b[0] == 'I' && b[1] == 'I' && b[2] == 0x2A && b[3] == 0x00)
                || (b[0] == 'M' && b[1] == 'M' && b[2] == 0x00 && b[3] == 0x2A));
    }

    private static boolean startsWithRtfMagic(byte[] b) {
        return b.length >= 5
                && b[0] == '{' && b[1] == '\\' && b[2] == 'r' && b[3] == 't' && b[4] == 'f';
    }

    private static boolean startsWithZipMagic(byte[] b) {
        return b.length >= 4
                && b[0] == 'P' && b[1] == 'K'
                && (b[2] == 0x03 || b[2] == 0x05 || b[2] == 0x07);
    }

    private static boolean startsWithOle2Magic(byte[] b) {
        return b.length >= 8
                && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF
                && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0;
    }

    private static boolean isDangerousOrUnsupportedBinary(byte[] b) {
        if (b.length >= 2 && b[0] == 'M' && b[1] == 'Z') return true; // PE/EXE
        if (b.length >= 4 && b[0] == 0x7F && b[1] == 'E' && b[2] == 'L' && b[3] == 'F') return true; // ELF
        if (b.length >= 4 && b[0] == '%' && b[1] == '!' && b[2] == 'P' && b[3] == 'S') return true; // PostScript
        if (b.length >= 2 && b[0] == 'B' && b[1] == 'M') return true; // BMP
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return true; // HEIC/MP4/ISO BMFF
        if (b.length >= 4 && b[0] == 'I' && b[1] == 'D' && b[2] == '3') return true; // MP3 ID3
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && ((b[1] & 0xE0) == 0xE0) && !startsWithJpegMagic(b)) return true; // MP3/AAC frame sync
        if (b.length >= 4 && b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') return true; // FLAC
        if (b.length >= 4 && b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') return true; // OGG
        if (b.length >= 4 && (b[0] & 0xFF) == 0x1A && b[1] == 0x45 && (b[2] & 0xFF) == 0xDF && (b[3] & 0xFF) == 0xA3) return true; // MKV/WEBM
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && !startsWithWebpMagic(b)) return true; // WAV/AVI/other RIFF
        if (b.length >= 6 && b[0] == 'R' && b[1] == 'a' && b[2] == 'r' && b[3] == '!'
                && b[4] == 0x1A && b[5] == 0x07) return true; // RAR
        if (b.length >= 6 && b[0] == 0x37 && b[1] == 0x7A && (b[2] & 0xFF) == 0xBC
                && (b[3] & 0xFF) == 0xAF && b[4] == 0x27 && b[5] == 0x1C) return true; // 7Z
        if (b.length >= 2 && b[0] == 0x1F && (b[1] & 0xFF) == 0x8B) return true; // GZIP
        if (b.length >= 4 && b[0] == 0x00 && b[1] == 0x00 && b[2] == 0x01
                && ((b[3] & 0xFF) == 0xBA || (b[3] & 0xFF) == 0xB3)) return true; // MPEG
        return false;
    }

    private static boolean isValidUtf8Text(byte[] bytes) {
        int sampleLimit = Math.min(bytes.length, 65536);
        for (int i = 0; i < sampleLimit; i++) {
            if (bytes[i] == 0x00) {
                return false;
            }
        }
        try {
            CharBuffer decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, sampleLimit));
            int total = decoded.length();
            if (total == 0) {
                return false;
            }
            int controlCount = 0;
            for (int i = 0; i < total; i++) {
                char c = decoded.charAt(i);
                if (Character.isISOControl(c) && c != '\r' && c != '\n' && c != '\t') {
                    controlCount++;
                }
            }
            return ((double) controlCount / total) < 0.05;
        } catch (CharacterCodingException e) {
            return false;
        }
    }
}
