package com.app.refirm.templates;

import com.app.refirm.templates.controller.TemplateDraftController;
import com.app.refirm.templates.controller.dto.WorkspaceDraftDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DraftStaleRecoveryTest {

    private static final String USER_ID = "user_draft_stale";

    private TemplateRegistryService registryService;
    private TemplateRecommendationService recommendationService;
    private WorkspaceDraftRepository draftRepository;
    private LegalWorkspaceRepository workspaceRepository;
    private HybridTemplateDraftService draftService;
    private TemplateDraftController controller;

    private UUID workspaceId;
    private UUID draftId;
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        registryService = mock(TemplateRegistryService.class);
        recommendationService = mock(TemplateRecommendationService.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        workspaceRepository = mock(LegalWorkspaceRepository.class);

        draftService = new HybridTemplateDraftService(
                workspaceRepository,
                draftRepository,
                mock(WorkspaceDocumentRepository.class),
                registryService,
                new TemplateFactResolver(),
                new TemplateRenderer()
        );

        controller = new TemplateDraftController(
                registryService,
                recommendationService,
                draftService,
                workspaceRepository,
                draftRepository
        );

        workspaceId = UUID.randomUUID();
        draftId = UUID.randomUUID();
        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(USER_ID);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, USER_ID))
                .thenReturn(Optional.of(workspace));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Stale POPULATING draft without active local run token is released on mutation")
    void stalePopulatingWithoutActiveRunIsReleased() {
        WorkspaceDraft stale = draft(DraftPopulationStatus.POPULATING, Instant.now().minus(25, ChronoUnit.MINUTES));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, USER_ID))
                .thenReturn(Optional.of(stale));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        List<DocumentBlock> blocks = List.of(
                new DocumentBlock("blk_1", BlockType.PARAGRAPH, null, null, null, null, false, null, "Clause", "Clause", List.of(), List.of(), Map.of()));

        WorkspaceDraft updated = draftService.replaceDocumentBlocks(
                workspaceId, draftId, USER_ID, blocks, "Updated Title", null);

        assertEquals(DraftPopulationStatus.FAILED, updated.getPopulationStatus());
        assertNotNull(updated.getPopulationError());
        verify(draftRepository, atLeast(2)).save(stale);
    }

    @Test
    @DisplayName("Fresh POPULATING draft still returns 409 Conflict")
    void freshPopulatingReturns409() {
        WorkspaceDraft fresh = draft(DraftPopulationStatus.POPULATING, Instant.now().minus(5, ChronoUnit.MINUTES));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, USER_ID))
                .thenReturn(Optional.of(fresh));

        List<DocumentBlock> blocks = List.of(
                new DocumentBlock("blk_1", BlockType.PARAGRAPH, null, null, null, null, false, null, "Clause", "Clause", List.of(), List.of(), Map.of()));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                draftService.replaceDocumentBlocks(workspaceId, draftId, USER_ID, blocks, null, null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    @DisplayName("Active local run token prevents stale release even if updatedAt is old")
    @SuppressWarnings("unchecked")
    void activeLocalRunTokenPreventsRelease() throws Exception {
        WorkspaceDraft oldWithActiveRun = draft(DraftPopulationStatus.POPULATING, Instant.now().minus(30, ChronoUnit.MINUTES));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, USER_ID))
                .thenReturn(Optional.of(oldWithActiveRun));

        Field f = HybridTemplateDraftService.class.getDeclaredField("activeRunTokens");
        f.setAccessible(true);
        Map<UUID, UUID> tokens = (Map<UUID, UUID>) f.get(draftService);
        tokens.put(draftId, UUID.randomUUID());

        List<DocumentBlock> blocks = List.of(
                new DocumentBlock("blk_1", BlockType.PARAGRAPH, null, null, null, null, false, null, "Clause", "Clause", List.of(), List.of(), Map.of()));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                draftService.replaceDocumentBlocks(workspaceId, draftId, USER_ID, blocks, null, null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertFalse(draftService.recoverStaleDraftIfNeeded(oldWithActiveRun));
    }

    @Test
    @DisplayName("GET of stale POPULATING draft recovers conditionally and re-reads FAILED draft")
    void getStaleDraftReturnsFailedAfterConditionalRecovery() {
        WorkspaceDraft stale = draft(DraftPopulationStatus.POPULATING, Instant.now().minus(25, ChronoUnit.MINUTES));
        WorkspaceDraft recovered = draft(DraftPopulationStatus.FAILED, Instant.now());
        recovered.setPopulationError("Draft population timed out (>20 minutes); retryable.");

        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, USER_ID))
                .thenReturn(Optional.of(stale))
                .thenReturn(Optional.of(recovered));
        when(draftRepository.markStalePopulatingDraftFailed(
                eq(draftId),
                eq(workspaceId),
                eq(USER_ID),
                eq(DraftPopulationStatus.POPULATING),
                eq(DraftPopulationStatus.FAILED),
                anyString(),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);

        ResponseEntity<WorkspaceDraftDTO> response = controller.getDraft(workspaceId, draftId, USER_ID);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(DraftPopulationStatus.FAILED, response.getBody().populationStatus());
        verify(draftRepository, times(2)).findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, USER_ID);
    }

    @Test
    @DisplayName("GET of fresh POPULATING draft performs no write and no re-read")
    void getFreshPopulatingDraftPerformsNoWrite() {
        WorkspaceDraft fresh = draft(DraftPopulationStatus.POPULATING, Instant.now().minus(2, ChronoUnit.MINUTES));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, USER_ID))
                .thenReturn(Optional.of(fresh));

        ResponseEntity<WorkspaceDraftDTO> response = controller.getDraft(workspaceId, draftId, USER_ID);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(DraftPopulationStatus.POPULATING, response.getBody().populationStatus());
        verify(draftRepository, times(1)).findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, USER_ID);
        verify(draftRepository, never()).markStalePopulatingDraftFailed(
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("GET of non-POPULATING draft performs no write and no re-read")
    void getNonPopulatingDraftPerformsNoWrite() {
        WorkspaceDraft idle = draft(DraftPopulationStatus.IDLE, Instant.now().minus(60, ChronoUnit.MINUTES));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, USER_ID))
                .thenReturn(Optional.of(idle));

        ResponseEntity<WorkspaceDraftDTO> response = controller.getDraft(workspaceId, draftId, USER_ID);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(DraftPopulationStatus.IDLE, response.getBody().populationStatus());
        verify(draftRepository, times(1)).findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, USER_ID);
        verify(draftRepository, never()).markStalePopulatingDraftFailed(
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    private WorkspaceDraft draft(DraftPopulationStatus status, Instant updatedAt) {
        WorkspaceDraft d = new WorkspaceDraft();
        d.setDraftId(draftId);
        d.setWorkspaceId(workspaceId);
        d.setClerkUserId(USER_ID);
        d.setTitle("Test Draft");
        d.setRenderedMarkdown("");
        d.setPopulationStatus(status);
        d.setUpdatedAt(updatedAt);
        return d;
    }
}
