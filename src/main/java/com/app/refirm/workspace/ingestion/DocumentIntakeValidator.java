package com.app.refirm.workspace.ingestion;

import com.app.refirm.workspace.domain.IngestionStatus;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Validates raw uploaded document bytes by size ceilings, binary magic signatures,
 * PDF trailer structure, and strict UTF-8 text validity before PDFBox or Vision OCR invocation.
 */
final class DocumentIntakeValidator {

    enum FileType {
        PDF,
        IMAGE,
        TEXT
    }

    record DetectedDocument(FileType type, String mimeType) {}

    private static final int PDF_EOF_TAIL_SCAN_BYTES = 4096;
    private static final Set<String> UNSUPPORTED_EXTENSIONS = Set.of(
            ".exe", ".dll", ".bin", ".zip", ".rar", ".7z", ".tar", ".gz",
            ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
            ".heic", ".heif", ".avif", ".bmp", ".gif", ".tif", ".tiff",
            ".mp4", ".mkv", ".mov", ".avi", ".mp3", ".wav", ".blend"
    );

    private DocumentIntakeValidator() {}

    static DetectedDocument validateAndDetect(String fileName, byte[] fileBytes, long maxFileSizeBytes) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_EMPTY_FILE,
                    "Uploaded file is empty (0 bytes)."
            );
        }

        if (maxFileSizeBytes > 0 && fileBytes.length > maxFileSizeBytes) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_UNSUPPORTED_FORMAT,
                    String.format("File size (%d bytes) exceeds maximum supported limit (%d bytes).",
                            fileBytes.length, maxFileSizeBytes)
            );
        }

        String lowerName = fileName != null ? fileName.trim().toLowerCase(Locale.ROOT) : "";

        // 1. Magic-byte detection takes precedence over untrusted filenames
        if (startsWithPdfMagic(fileBytes)) {
            validatePdfTrailer(fileBytes);
            return new DetectedDocument(FileType.PDF, "application/pdf");
        }
        if (startsWithJpegMagic(fileBytes)) {
            return new DetectedDocument(FileType.IMAGE, "image/jpeg");
        }
        if (startsWithPngMagic(fileBytes)) {
            return new DetectedDocument(FileType.IMAGE, "image/png");
        }
        if (startsWithWebpMagic(fileBytes)) {
            return new DetectedDocument(FileType.IMAGE, "image/webp");
        }

        // 2. Reject known unsupported binary signatures explicitly
        if (isUnsupportedBinarySignature(fileBytes)) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_UNSUPPORTED_FORMAT,
                    "Unsupported binary file format. Supported formats: PDF, JPEG, PNG, WEBP, and UTF-8 text/Markdown."
            );
        }

        // 3. Reject mismatched extensions whose magic headers are missing/corrupt
        if (lowerName.endsWith(".pdf")) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "Corrupted or invalid PDF file: missing %PDF- header."
            );
        }
        if (lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")
                || lowerName.endsWith(".png") || lowerName.endsWith(".webp")) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "Corrupted or invalid image file: magic header does not match file extension."
            );
        }
        for (String ext : UNSUPPORTED_EXTENSIONS) {
            if (lowerName.endsWith(ext)) {
                throw new DocumentExtractionException(
                        IngestionStatus.FAILED_UNSUPPORTED_FORMAT,
                        "Unsupported file format (" + ext + "). Supported formats: PDF, JPEG, PNG, WEBP, and UTF-8 text/Markdown."
                );
            }
        }

        // 4. Verify strict UTF-8 text (no NUL bytes, valid UTF-8 sequences, printable text)
        if (!isValidUtf8Text(fileBytes)) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_UNSUPPORTED_FORMAT,
                    "Unsupported or corrupted non-text binary payload."
            );
        }

        return new DetectedDocument(FileType.TEXT, "text/plain");
    }

    private static void validatePdfTrailer(byte[] fileBytes) {
        int tailLen = Math.min(fileBytes.length, PDF_EOF_TAIL_SCAN_BYTES);
        int offset = fileBytes.length - tailLen;
        String tail = new String(fileBytes, offset, tailLen, StandardCharsets.ISO_8859_1);
        if (!tail.contains("%%EOF")) {
            throw new DocumentExtractionException(
                    IngestionStatus.FAILED_CORRUPTED,
                    "PDF file appears truncated or corrupted (missing %%EOF trailer)."
            );
        }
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

    private static boolean isUnsupportedBinarySignature(byte[] b) {
        if (b.length >= 2 && b[0] == 'M' && b[1] == 'Z') return true; // PE/EXE
        if (b.length >= 4 && b[0] == 0x7F && b[1] == 'E' && b[2] == 'L' && b[3] == 'F') return true; // ELF
        if (b.length >= 4 && b[0] == 'P' && b[1] == 'K' && (b[2] == 0x03 || b[2] == 0x05 || b[2] == 0x07)) return true; // ZIP/DOCX/XLSX
        if (b.length >= 4 && b[0] == '%' && b[1] == '!' && b[2] == 'P' && b[3] == 'S') return true; // PostScript
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return true; // GIF
        if (b.length >= 4 && ((b[0] == 'I' && b[1] == 'I' && b[2] == 0x2A && b[3] == 0x00)
                || (b[0] == 'M' && b[1] == 'M' && b[2] == 0x00 && b[3] == 0x2A))) return true; // TIFF
        if (b.length >= 2 && b[0] == 'B' && b[1] == 'M') return true; // BMP
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return true; // HEIC/MP4/ISO BMFF
        if (b.length >= 8 && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF
                && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0) return true; // Legacy OLE DOC/XLS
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
