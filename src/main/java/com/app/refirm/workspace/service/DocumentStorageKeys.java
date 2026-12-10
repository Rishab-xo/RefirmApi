package com.app.refirm.workspace.service;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Authoritative builder and validator for private object storage keys.
 * User documents are stored strictly at {@code users/{clerkUserId}/documents/{documentId}/original}
 * with no derived folders or matter-specific path nesting.
 */
public final class DocumentStorageKeys {

    private static final String USERS_PREFIX = "users/";
    private static final String STAGING_PREFIX = "staging/";
    private static final String WORKSPACES_PREFIX = "workspaces/";
    private static final Pattern SAFE_SEGMENT = Pattern.compile("^[A-Za-z0-9._-]+$");
    private static final Pattern USER_DOC_ORIGINAL_KEY =
            Pattern.compile("^users/[A-Za-z0-9._-]+/documents/[A-Za-z0-9._-]+/original$");
    private static final Pattern STAGING_RAW_KEY =
            Pattern.compile("^staging/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+/raw$");

    private DocumentStorageKeys() {}

    /**
     * Generates the authoritative S3 key for a user-uploaded document's original bytes:
     * {@code users/{clerkUserId}/documents/{documentId}/original}.
     */
    public static String userDocumentOriginalKey(String clerkUserId, UUID documentId) {
        if (documentId == null) {
            throw new IllegalArgumentException("documentId must not be null");
        }
        return userDocumentOriginalKey(clerkUserId, documentId.toString());
    }

    /**
     * Generates the authoritative S3 key for a user-uploaded document's original bytes:
     * {@code users/{clerkUserId}/documents/{documentId}/original}.
     */
    public static String userDocumentOriginalKey(String clerkUserId, String documentId) {
        String cleanUserId = validateSegment(clerkUserId, "clerkUserId");
        String cleanDocumentId = validateSegment(documentId, "documentId");
        return USERS_PREFIX + cleanUserId + "/documents/" + cleanDocumentId + "/original";
    }

    /**
     * Generates the authoritative S3 key for a staged upload's raw bytes:
     * {@code staging/{clerkUserId}/{uploadSessionId}/raw}.
     */
    public static String stagingRawKey(String clerkUserId, UUID uploadSessionId) {
        if (uploadSessionId == null) {
            throw new IllegalArgumentException("uploadSessionId must not be null");
        }
        return stagingRawKey(clerkUserId, uploadSessionId.toString());
    }

    /**
     * Generates the authoritative S3 key for a staged upload's raw bytes:
     * {@code staging/{clerkUserId}/{uploadSessionId}/raw}.
     */
    public static String stagingRawKey(String clerkUserId, String uploadSessionId) {
        String cleanUserId = validateSegment(clerkUserId, "clerkUserId");
        String cleanSessionId = validateSegment(uploadSessionId, "uploadSessionId");
        return STAGING_PREFIX + cleanUserId + "/" + cleanSessionId + "/raw";
    }

    /**
     * Returns true strictly for canonical user-document original keys
     * ({@code users/{clerkUserId}/documents/{documentId}/original}).
     * Rejects derived/, matter-nested, or multi-segment variants.
     */
    public static boolean isUserDocumentOriginalKey(String key) {
        return key != null && !key.contains("..") && USER_DOC_ORIGINAL_KEY.matcher(key).matches();
    }

    /**
     * Returns true strictly for canonical staging raw keys
     * ({@code staging/{clerkUserId}/{uploadSessionId}/raw}).
     */
    public static boolean isStagingRawKey(String key) {
        return key != null && !key.contains("..") && STAGING_RAW_KEY.matcher(key).matches();
    }

    /**
     * Returns true for legacy workspace-scoped storage keys ({@code workspaces/...}).
     */
    public static boolean isLegacyWorkspaceKey(String key) {
        return key != null
                && key.startsWith(WORKSPACES_PREFIX)
                && key.length() > WORKSPACES_PREFIX.length()
                && !key.contains("..")
                && !key.contains("\\");
    }

    /**
     * Returns true when the key is a canonical user-document original key,
     * a canonical staging raw key, or a legacy workspace key.
     */
    public static boolean isValidStorageKey(String key) {
        return isUserDocumentOriginalKey(key) || isStagingRawKey(key) || isLegacyWorkspaceKey(key);
    }

    private static String validateSegment(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.contains("..") || !SAFE_SEGMENT.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid " + fieldName + " for S3 storage key");
        }
        return trimmed;
    }
}
