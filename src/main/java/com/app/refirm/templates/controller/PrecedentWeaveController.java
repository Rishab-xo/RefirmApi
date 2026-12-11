package com.app.refirm.templates.controller;

import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinPrecedentRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinPrecedentResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PrecedentSearchHitDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.RecommendedPrecedentDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsApplyRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsApplyResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsPreviewRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsPreviewResponse;
import com.app.refirm.templates.service.PrecedentWorkspaceSearchAndRecommendService;
import com.app.refirm.templates.service.SurgicalPrecedentWeaveService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * REST endpoints for Fast Case-Name/Citation Search, Matter-Ranked Precedent Recommendations,
 * Counsel Pinning/Custom Citations, and Surgical Block-Level Precedent Weaving (Preview -> Apply).
 */
@RestController
public class PrecedentWeaveController {

    private final PrecedentWorkspaceSearchAndRecommendService searchAndRecommendService;
    private final SurgicalPrecedentWeaveService surgicalWeaveService;

    public PrecedentWeaveController(
            PrecedentWorkspaceSearchAndRecommendService searchAndRecommendService,
            SurgicalPrecedentWeaveService surgicalWeaveService
    ) {
        this.searchAndRecommendService = searchAndRecommendService;
        this.surgicalWeaveService = surgicalWeaveService;
    }

    @GetMapping({"/precedents/search", "/api/precedents/search", "/api/v1.0/precedents/search"})
    public ResponseEntity<List<PrecedentSearchHitDTO>> searchPrecedents(
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "limit", defaultValue = "10") int limit
    ) {
        return ResponseEntity.ok(searchAndRecommendService.searchPrecedents(q, limit));
    }

    @GetMapping({
            "/workspaces/{workspaceId}/precedents/recommended",
            "/api/workspaces/{workspaceId}/precedents/recommended",
            "/api/v1.0/workspaces/{workspaceId}/precedents/recommended"
    })
    public ResponseEntity<List<RecommendedPrecedentDTO>> recommendPrecedents(
            @PathVariable UUID workspaceId,
            @RequestParam(value = "draftId", required = false) UUID draftId,
            @RequestParam(value = "limit", defaultValue = "8") int limit,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(searchAndRecommendService.recommendForWorkspace(workspaceId, draftId, clerkUserId, limit));
    }

    @PostMapping({
            "/workspaces/{workspaceId}/precedents/pin",
            "/api/workspaces/{workspaceId}/precedents/pin",
            "/api/v1.0/workspaces/{workspaceId}/precedents/pin"
    })
    public ResponseEntity<PinPrecedentResponse> pinPrecedent(
            @PathVariable UUID workspaceId,
            @RequestBody PinPrecedentRequest request,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(searchAndRecommendService.pinPrecedent(workspaceId, clerkUserId, request));
    }

    @DeleteMapping({
            "/workspaces/{workspaceId}/precedents/{authorityId}",
            "/api/workspaces/{workspaceId}/precedents/{authorityId}",
            "/api/v1.0/workspaces/{workspaceId}/precedents/{authorityId}"
    })
    public ResponseEntity<Map<String, Object>> unpinPrecedent(
            @PathVariable UUID workspaceId,
            @PathVariable String authorityId,
            @RequestParam(value = "draftId", required = false) UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(searchAndRecommendService.unpinPrecedent(workspaceId, clerkUserId, authorityId, draftId));
    }

    @PostMapping({
            "/drafts/{draftId}/weave-precedents/preview",
            "/api/drafts/{draftId}/weave-precedents/preview",
            "/api/v1.0/drafts/{draftId}/weave-precedents/preview",
            "/workspaces/{workspaceId}/drafts/{draftId}/weave-precedents/preview",
            "/api/workspaces/{workspaceId}/drafts/{draftId}/weave-precedents/preview",
            "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/weave-precedents/preview"
    })
    public ResponseEntity<WeavePrecedentsPreviewResponse> previewWeave(
            @PathVariable UUID draftId,
            @PathVariable(value = "workspaceId", required = false) UUID workspaceId,
            @RequestBody WeavePrecedentsPreviewRequest request,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(surgicalWeaveService.previewWeave(draftId, clerkUserId, workspaceId, request));
    }

    @PostMapping({
            "/drafts/{draftId}/weave-precedents/apply",
            "/api/drafts/{draftId}/weave-precedents/apply",
            "/api/v1.0/drafts/{draftId}/weave-precedents/apply",
            "/workspaces/{workspaceId}/drafts/{draftId}/weave-precedents/apply",
            "/api/workspaces/{workspaceId}/drafts/{draftId}/weave-precedents/apply",
            "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/weave-precedents/apply"
    })
    public ResponseEntity<WeavePrecedentsApplyResponse> applyWeave(
            @PathVariable UUID draftId,
            @PathVariable(value = "workspaceId", required = false) UUID workspaceId,
            @RequestBody WeavePrecedentsApplyRequest request,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(surgicalWeaveService.applyWeave(draftId, clerkUserId, workspaceId, request));
    }

    /**
     * Resolves the caller strictly from the authenticated JWT principal in the SecurityContext.
     * The optional {@code X-Clerk-User-Id} header is never trusted as identity: when present it must
     * match the authenticated principal, otherwise the request is rejected with 403.
     */
    private String getAuthenticatedUserId(String headerUserId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || "anonymousUser".equalsIgnoreCase(authentication.getName())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        String principalUserId = authentication.getName().trim();
        if (headerUserId != null && !headerUserId.isBlank() && !principalUserId.equals(headerUserId.trim())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "X-Clerk-User-Id does not match the authenticated user.");
        }
        return principalUserId;
    }
}
