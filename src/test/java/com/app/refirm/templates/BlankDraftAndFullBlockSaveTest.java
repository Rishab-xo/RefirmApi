package com.app.refirm.templates;

import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.DraftHealthService;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3B: Blank Draft Initialization, PUT /blocks Save & Null templateId Guards")
class BlankDraftAndFullBlockSaveTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceDocumentRepository documentRepository;
    private HybridTemplateDraftService draftService;
    private DraftHealthService healthService;

    private final UUID workspaceId = UUID.randomUUID();
    private final String clerkUserId = "user_blank_draft";
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        ChatClient chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        TemplateRegistryService registry = new TemplateRegistryService(new ObjectMapper());
        registry.loadTemplates();

        draftService = new HybridTemplateDraftService(
                workspaceRepository,
                draftRepository,
                documentRepository,
                registry,
                new TemplateFactResolver(),
                new TemplateRenderer(),
                chatClient,
                new DocumentIntegrityPromptFormatter(),
                null,
                false,
                null,
                null, null, null, null, null, null,
                new AuthorityFirewallSanitizer(),
                new DomainStatuteFilter(),
                new ArgumentSheetPublicSanitizer(),
                new TemplateToBlockParser(),
                new DocumentBlockRenderer(),
                null,
                false
        );

        healthService = new DraftHealthService(
                workspaceRepository, draftRepository, null, null, null, registry, null
        );

        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void initializesBlankDraftSavesFullBlockArrayWithTableAndResolvesParticularsSafely() {
        WorkspaceDraft blank = draftService.initializeBlankDraft(
                workspaceId, clerkUserId, "Custom Reply Draft", CourtFormatProfile.HC_A4, Map.of()
        );
        assertNull(blank.getTemplateId());
        assertEquals(DraftSourceType.BLANK, blank.getSourceType());
        assertEquals(CourtFormatProfile.HC_A4, blank.getCourtFormatProfile());
        assertEquals(1, blank.getDocumentBlocks().size());
        assertEquals("blk_00", blank.getDocumentBlocks().get(0).blockId());

        UUID draftId = blank.getDraftId();
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(blank));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(blank));

        List<DocumentBlock> editedBlocks = List.of(
                new DocumentBlock("blk_00", BlockType.CAUSE_TITLE, BlockRole.HEADER, null, "Cause Title",
                        BlockAlign.CENTER, false, BlockStatus.STATIC,
                        "BEFORE THE HON'BLE HIGH COURT OF DELHI", null, List.of(), List.of(), Map.of()),
                new DocumentBlock(null, BlockType.TABLE, BlockRole.BOILERPLATE, null, "List of Dates",
                        BlockAlign.LEFT, false, BlockStatus.STATIC,
                        "", "", List.of(), List.of(),
                        Map.of(
                                "headers", List.of("Date", "Event", "Claim"),
                                "rows", List.of(List.of("10.01.2026", "Agreement signed", "{{FACT:disputeAmount}}"))
                        )),
                new DocumentBlock("blk_02", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, null,
                        BlockAlign.JUSTIFY, false, BlockStatus.STATIC,
                        "Respondent {{FACT:customParty}} breached the undertaking.", null, List.of(), List.of(), Map.of())
        );

        WorkspaceDraft saved = draftService.replaceDocumentBlocks(
                workspaceId, draftId, clerkUserId, editedBlocks, "Updated Reply", CourtFormatProfile.HC_LEGAL
        );

        assertEquals(2, saved.getVersion());
        assertEquals("Updated Reply", saved.getTitle());
        assertEquals(CourtFormatProfile.HC_LEGAL, saved.getCourtFormatProfile());
        assertEquals(3, saved.getDocumentBlocks().size());
        assertTrue(saved.getDocumentBlocks().get(1).blockId().startsWith("blk_"));
        assertTrue(saved.getMissingParticularKeys().contains("disputeAmount"));
        assertTrue(saved.getMissingParticularKeys().contains("customParty"));
        assertTrue(saved.getRenderedMarkdown().contains("| Date | Event | Claim |"));
        assertTrue(saved.getRenderedMarkdown().contains("[FILL: Custom Party]"));

        // DraftHealthService handles null templateId cleanly
        DraftHealthReportDTO healthWithMissing = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("BLOCKED", healthWithMissing.overallStatus());
        assertTrue(healthWithMissing.checks().stream().anyMatch(c -> "MISSING_PARTICULARS".equals(c.code())));

        // Updating particulars resolves blanks across TABLE + PARAGRAPH blocks without templateId
        WorkspaceDraft filled = draftService.updateParticulars(
                workspaceId, draftId, clerkUserId,
                Map.of("customParty", "Apex Logistics Pvt. Ltd.", "disputeAmount", "₹2,50,000/-")
        );
        assertTrue(filled.getMissingParticularKeys().isEmpty());
        assertTrue(filled.getRenderedMarkdown().contains("Apex Logistics Pvt. Ltd."));
        assertTrue(filled.getRenderedMarkdown().contains("₹2,50,000/-"));
        assertEquals("READY", healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId).overallStatus());
    }

    @Test
    void rejectsPopulatingBlankDraftWith400AndPopulatingConflictWith409() {
        WorkspaceDraft blank = draftService.initializeBlankDraft(
                workspaceId, clerkUserId, "Blank Brief", CourtFormatProfile.DISTRICT_STANDARD, Map.of()
        );
        UUID draftId = blank.getDraftId();
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(blank));

        ResponseStatusException populateEx = assertThrows(ResponseStatusException.class,
                () -> draftService.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null));
        assertEquals(HttpStatus.BAD_REQUEST, populateEx.getStatusCode());

        // Duplicate blockId rejected with 400
        List<DocumentBlock> dupes = List.of(
                new DocumentBlock("blk_dup", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, null,
                        BlockAlign.LEFT, false, BlockStatus.STATIC, "One", "One", List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_dup", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, null,
                        BlockAlign.LEFT, false, BlockStatus.STATIC, "Two", "Two", List.of(), List.of(), Map.of())
        );
        ResponseStatusException dupEx = assertThrows(ResponseStatusException.class,
                () -> draftService.replaceDocumentBlocks(workspaceId, draftId, clerkUserId, dupes, null, null));
        assertEquals(HttpStatus.BAD_REQUEST, dupEx.getStatusCode());

        // POPULATING draft rejects full-block replace with 409 Conflict
        blank.setPopulationStatus(DraftPopulationStatus.POPULATING);
        ResponseStatusException busyEx = assertThrows(ResponseStatusException.class,
                () -> draftService.replaceDocumentBlocks(workspaceId, draftId, clerkUserId, List.of(), null, null));
        assertEquals(HttpStatus.CONFLICT, busyEx.getStatusCode());
    }

    @Test
    void replaceDocumentBlocksPreservesCitationsProvenanceAiKeyAndStatusWhenOmittedByEditor() {
        UUID docId = UUID.randomUUID();
        WorkspaceDraft existingDraft = new WorkspaceDraft();
        existingDraft.setDraftId(UUID.randomUUID());
        existingDraft.setWorkspaceId(workspaceId);
        existingDraft.setClerkUserId(clerkUserId);
        existingDraft.setVersion(2);
        existingDraft.setPopulationStatus(DraftPopulationStatus.IDLE);
        existingDraft.setDocumentBlocks(List.of(
                new DocumentBlock(
                        "B04",
                        BlockType.AI_SECTION,
                        BlockRole.AI_BODY,
                        "grounds_of_bail",
                        "Grounds of Bail",
                        BlockAlign.JUSTIFY,
                        false,
                        BlockStatus.READY,
                        "Original text relying on Arnesh Kumar.",
                        "Original text relying on Arnesh Kumar.",
                        List.of("Arnesh Kumar v. State of Bihar ((2014) 8 SCC 273)"),
                        List.of(new DocumentBlock.BlockProvenanceRef(docId, "FIR_Record.pdf", 2)),
                        Map.of("draftingInstruction", "Cite Arnesh Kumar safeguards.")
                )
        ));

        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(existingDraft.getDraftId(), workspaceId, clerkUserId))
                .thenReturn(Optional.of(existingDraft));

        // TipTap serializes a typo edit omitting citationsUsed, provenanceRefs, aiBlockKey, title, status, and meta
        DocumentBlock strippedPayload = new DocumentBlock(
                "B04",
                BlockType.AI_SECTION,
                BlockRole.AI_BODY,
                null,
                null,
                BlockAlign.JUSTIFY,
                false,
                null,
                "Updated text fixing typo and relying on Arnesh Kumar.",
                null,
                null,
                null,
                null
        );

        WorkspaceDraft updated = draftService.replaceDocumentBlocks(
                workspaceId, existingDraft.getDraftId(), clerkUserId, List.of(strippedPayload), null, null
        );

        DocumentBlock savedBlock = updated.getDocumentBlocks().get(0);
        assertEquals("grounds_of_bail", savedBlock.aiBlockKey());
        assertEquals("Grounds of Bail", savedBlock.title());
        assertEquals(BlockStatus.READY, savedBlock.status());
        assertEquals(List.of("Arnesh Kumar v. State of Bihar ((2014) 8 SCC 273)"), savedBlock.citationsUsed());
        assertEquals(1, savedBlock.provenanceRefs().size());
        assertEquals(docId, savedBlock.provenanceRefs().get(0).documentId());
        assertEquals("Cite Arnesh Kumar safeguards.", savedBlock.meta().get("draftingInstruction"));
        assertEquals("Updated text fixing typo and relying on Arnesh Kumar.", updated.getGeneratedAiBlocks().get("grounds_of_bail"));
    }
}
