package com.app.refirm.workspace;

import com.app.refirm.workspace.service.DocumentStorageKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DocumentStorageKeysTest {

    @Test
    @DisplayName("Generates canonical user document original key without derived or matter nesting")
    void generatesCanonicalOriginalKey() {
        assertEquals(
                "users/user123/documents/document456/original",
                DocumentStorageKeys.userDocumentOriginalKey("user123", "document456")
        );

        UUID docId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        assertEquals(
                "users/user_abc123/documents/550e8400-e29b-41d4-a716-446655440000/original",
                DocumentStorageKeys.userDocumentOriginalKey("user_abc123", docId)
        );
    }

    @Test
    @DisplayName("Validates canonical original keys and legacy workspace keys while rejecting derived/matter keys")
    void rejectsDerivedAndInvalidKeys() {
        assertTrue(DocumentStorageKeys.isUserDocumentOriginalKey("users/user123/documents/document456/original"));
        assertTrue(DocumentStorageKeys.isValidStorageKey("users/user123/documents/document456/original"));
        assertTrue(DocumentStorageKeys.isValidStorageKey("workspaces/ws-1/doc-1/contract.pdf"));

        assertFalse(DocumentStorageKeys.isValidStorageKey("users/user123/documents/document456/derived"));
        assertFalse(DocumentStorageKeys.isValidStorageKey("users/user123/documents/document456/derived/ocr.json.gz"));
        assertFalse(DocumentStorageKeys.isValidStorageKey("users/user123/documents/document456/pages/1"));
        assertFalse(DocumentStorageKeys.isValidStorageKey("users/user123/matters/m1/documents/document456/original"));
        assertFalse(DocumentStorageKeys.isValidStorageKey("users/user123/documents/document456/contract.pdf"));
        assertFalse(DocumentStorageKeys.isValidStorageKey("judgments/SC/1.json.gz"));

        assertThrows(IllegalArgumentException.class,
                () -> DocumentStorageKeys.userDocumentOriginalKey("user/with/slash", "doc1"));
        assertThrows(IllegalArgumentException.class,
                () -> DocumentStorageKeys.userDocumentOriginalKey("user123", "doc1/derived"));
        assertThrows(IllegalArgumentException.class,
                () -> DocumentStorageKeys.userDocumentOriginalKey(" ", "doc1"));
    }
}
