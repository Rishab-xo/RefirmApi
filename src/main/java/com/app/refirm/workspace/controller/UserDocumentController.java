package com.app.refirm.workspace.controller;

import com.app.refirm.workspace.controller.dto.DocumentDownloadUrlResponse;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * REST controller for AWS S3 user-specific document upload initiation, confirmation, listing, and download.
 * Served under {@code /api/v1.0/documents} via {@code server.servlet.context-path=/api/v1.0}.
 * Strictly derives user identity from the verified Clerk Spring Security principal.
 */
@RestController
@RequestMapping("/documents")
public class UserDocumentController {

    private final UserDocumentStorageService userDocumentStorageService;

    @Autowired
    public UserDocumentController(UserDocumentStorageService userDocumentStorageService) {
        this.userDocumentStorageService = userDocumentStorageService;
    }

    /**
     * GET /api/v1.0/documents?workspaceId={optional}
     * Lists active (non-deleted) documents owned by the authenticated user, newest first.
     */
    @GetMapping
    public ResponseEntity<List<UserDocumentResponse>> listDocuments(
            @RequestParam(value = "workspaceId", required = false) UUID workspaceId,
            Authentication authentication
    ) {
        String clerkUserId = requireAuthenticatedUserId(authentication);
        return ResponseEntity.ok(userDocumentStorageService.listDocuments(clerkUserId, workspaceId));
    }

    /**
     * GET /api/v1.0/documents/{documentId}/download
     * Verifies ownership, verifies S3 object presence, and returns a short-lived presigned GET URL.
     */
    @GetMapping("/{documentId}/download")
    public ResponseEntity<DocumentDownloadUrlResponse> downloadDocument(
            @PathVariable UUID documentId,
            Authentication authentication
    ) {
        String clerkUserId = requireAuthenticatedUserId(authentication);
        return ResponseEntity.ok(userDocumentStorageService.getDownloadUrl(clerkUserId, documentId));
    }

    /**
     * DELETE /api/v1.0/documents/{documentId}
     * Soft-deletes a user document in PostgreSQL and safely cleans up its S3 object when unreferenced.
     */
    @DeleteMapping("/{documentId}")
    public ResponseEntity<Void> deleteDocument(
            @PathVariable UUID documentId,
            Authentication authentication
    ) {
        String clerkUserId = requireAuthenticatedUserId(authentication);
        userDocumentStorageService.deleteDocument(clerkUserId, documentId);
        return ResponseEntity.noContent().build();
    }

    /**
     * POST /api/v1.0/documents/upload/initiate
     * Validates metadata and optional Matter access, creates an UPLOADING document row,
     * and returns a short-lived S3 presigned PUT URL.
     */
    @PostMapping("/upload/initiate")
    public ResponseEntity<InitiateDocumentUploadResponse> initiateUpload(
            @RequestBody InitiateDocumentUploadRequest request,
            Authentication authentication
    ) {
        String clerkUserId = requireAuthenticatedUserId(authentication);
        InitiateDocumentUploadResponse response = userDocumentStorageService.initiateUpload(clerkUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * POST /api/v1.0/documents/{documentId}/confirm
     * Verifies the uploaded object in S3 via existence/HEAD checks and transitions document status.
     */
    @PostMapping("/{documentId}/confirm")
    public ResponseEntity<UserDocumentResponse> confirmUpload(
            @PathVariable UUID documentId,
            Authentication authentication
    ) {
        String clerkUserId = requireAuthenticatedUserId(authentication);
        UserDocumentResponse response = userDocumentStorageService.confirmUpload(clerkUserId, documentId);
        return ResponseEntity.ok(response);
    }

    private String requireAuthenticatedUserId(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || "anonymousUser".equalsIgnoreCase(authentication.getName().trim())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return authentication.getName().trim();
    }
}
