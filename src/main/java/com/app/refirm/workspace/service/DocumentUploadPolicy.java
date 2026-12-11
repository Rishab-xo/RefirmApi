package com.app.refirm.workspace.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Validates user document upload metadata (safe filename, allowed file/MIME types, and size bounds)
 * without coupling upload acceptance to OCR/parser support.
 */
public final class DocumentUploadPolicy {

    private static final int MAX_FILENAME_LENGTH = 255;

    public enum FileCategory {
        PDF,
        OFFICE_DOCUMENT,
        IMAGE,
        TEXT,
        REJECTED_BINARY,
        MEDIA,
        UNSUPPORTED
    }

    private static final Map<String, Set<String>> ALLOWED_MIME_BY_EXTENSION = Map.ofEntries(
            Map.entry("pdf", Set.of("application/pdf")),
            Map.entry("doc", Set.of("application/msword")),
            Map.entry("docx", Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
            Map.entry("xls", Set.of("application/vnd.ms-excel")),
            Map.entry("xlsx", Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")),
            Map.entry("ppt", Set.of("application/vnd.ms-powerpoint")),
            Map.entry("pptx", Set.of("application/vnd.openxmlformats-officedocument.presentationml.presentation")),
            Map.entry("png", Set.of("image/png")),
            Map.entry("jpg", Set.of("image/jpeg")),
            Map.entry("jpeg", Set.of("image/jpeg")),
            Map.entry("webp", Set.of("image/webp")),
            Map.entry("gif", Set.of("image/gif")),
            Map.entry("tif", Set.of("image/tiff")),
            Map.entry("tiff", Set.of("image/tiff")),
            Map.entry("txt", Set.of("text/plain")),
            Map.entry("md", Set.of("text/markdown", "text/x-markdown", "text/plain")),
            Map.entry("csv", Set.of("text/csv", "application/csv", "application/vnd.ms-excel", "text/plain")),
            Map.entry("json", Set.of("application/json", "text/json", "text/plain")),
            Map.entry("xml", Set.of("application/xml", "text/xml", "text/plain")),
            Map.entry("html", Set.of("text/html", "application/xhtml+xml")),
            Map.entry("rtf", Set.of("application/rtf", "text/rtf"))
    );

    private static final Set<String> OCR_PROCESSABLE_EXTENSIONS = Set.of(
            "pdf", "png", "jpg", "jpeg", "webp", "txt"
    );

    public record ValidatedMetadata(
            String fileName,
            String extension,
            String mimeType,
            long fileSizeBytes
    ) {}

    private DocumentUploadPolicy() {}

    public static ValidatedMetadata validateInitiation(
            String rawFileName,
            String rawMimeType,
            Long fileSizeBytes,
            long maxFileSizeBytes
    ) {
        String fileName = validateFileName(rawFileName);
        String extension = extractExtension(fileName);
        Set<String> allowedMimes = ALLOWED_MIME_BY_EXTENSION.get(extension);
        if (allowedMimes == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unsupported file extension. Allowed: pdf, doc, docx, xls, xlsx, ppt, pptx, png, jpg, jpeg, webp, gif, tif, tiff, txt, md, csv, json, xml, html, rtf");
        }

        String normalizedMime = normalizeMimeType(rawMimeType);
        if (normalizedMime == null || !allowedMimes.contains(normalizedMime)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unsupported or mismatched mimeType for ." + extension + " file");
        }

        if (fileSizeBytes == null || fileSizeBytes <= 0 || fileSizeBytes > maxFileSizeBytes) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "fileSizeBytes must be between 1 byte and " + maxFileSizeBytes + " bytes");
        }

        return new ValidatedMetadata(fileName, extension, normalizedMime, fileSizeBytes);
    }

    public static boolean isOcrProcessable(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return false;
        }
        String ext = extractExtension(fileName.trim());
        return OCR_PROCESSABLE_EXTENSIONS.contains(ext);
    }

    public static FileCategory classifyExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return FileCategory.UNSUPPORTED;
        }
        String ext = extractExtension(fileName.trim());
        return switch (ext) {
            case "pdf" -> FileCategory.PDF;
            case "doc", "docx", "xls", "xlsx", "ppt", "pptx" -> FileCategory.OFFICE_DOCUMENT;
            case "jpg", "jpeg", "png", "webp", "gif", "tif", "tiff" -> FileCategory.IMAGE;
            case "txt", "md", "csv", "json", "xml", "html", "rtf" -> FileCategory.TEXT;
            case "mp3", "wav", "flac", "aac", "ogg", "m4a", "mp4", "mkv", "avi", "mov", "webm", "mpeg", "mpg" ->
                    FileCategory.MEDIA;
            case "exe", "dll", "elf", "apk", "bin", "zip", "rar", "7z", "tar", "gz", "iso", "dmg" ->
                    FileCategory.REJECTED_BINARY;
            default -> FileCategory.UNSUPPORTED;
        };
    }

    private static String validateFileName(String rawFileName) {
        if (rawFileName == null || rawFileName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "fileName is required");
        }
        for (int i = 0; i < rawFileName.length(); i++) {
            if (rawFileName.charAt(i) < 0x20) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Invalid fileName: control characters are not allowed");
            }
        }
        String trimmed = rawFileName.trim();
        if (trimmed.length() > MAX_FILENAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "fileName must not exceed " + MAX_FILENAME_LENGTH + " characters");
        }
        if (trimmed.contains("..") || trimmed.contains("/") || trimmed.contains("\\")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid fileName: path traversal or directory separators are not allowed");
        }
        return trimmed;
    }

    private static String extractExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static String normalizeMimeType(String rawMimeType) {
        if (rawMimeType == null || rawMimeType.isBlank()) {
            return null;
        }
        String base = rawMimeType.trim().toLowerCase(Locale.ROOT);
        int semi = base.indexOf(';');
        if (semi >= 0) {
            base = base.substring(0, semi).trim();
        }
        if ("image/jpg".equals(base)) {
            return "image/jpeg";
        }
        return base.isBlank() ? null : base;
    }
}
