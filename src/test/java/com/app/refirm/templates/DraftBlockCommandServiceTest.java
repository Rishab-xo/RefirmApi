package com.app.refirm.templates;

import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.dto.InspectorDTOs.JudgmentAuthorityCard;
import com.app.refirm.inspector.dto.JudgmentLibraryDTOs.JudgmentSearchResponse;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.JudgmentLibraryService;
import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.templates.controller.dto.BlockCommandRequest;
import com.app.refirm.templates.controller.dto.BlockCommandResponse;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftBlockCommandType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.DraftBlockCommandService;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3B: Surgical DraftBlockCommandService & Zero-Hallucination /add-precedent Tests")
class DraftBlockCommandServiceTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceContextNoteRepository contextNoteRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private PrecedentIndexRepository precedentIndexRepository;
    private JudgmentLibraryService judgmentLibraryService;
    private WorkspacePageSearchService pageSearchService;
    private ChatClient chatClient;
    private DraftBlockCommandService commandService;

    private final UUID workspaceId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final String clerkUserId = "user_cmd_3b";
    private LegalWorkspace workspace;
    private WorkspaceDraft draft;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        contextNoteRepository = mock(WorkspaceContextNoteRepository.class);
        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        precedentIndexRepository = mock(PrecedentIndexRepository.class);
        judgmentLibraryService = mock(JudgmentLibraryService.class);
        pageSearchService = mock(WorkspacePageSearchService.class);
        chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        commandService = new DraftBlockCommandService(
                workspaceRepository,
                draftRepository,
                documentRepository,
                chatClient,
                null,
                false,
                null,
                contextNoteRepository,
                savedAuthorityRepository,
                precedentIndexRepository,
                judgmentLibraryService,
                pageSearchService,
                mock(LegalRetrievalService.class),
                new DomainStatuteFilter(),
                new AuthorityFirewallSanitizer(),
                null,
                new DocumentBlockRenderer()
        );

        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CRIMINAL);

        draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setVersion(1);
        draft.setPopulationStatus(DraftPopulationStatus.IDLE);
        draft.setDocumentBlocks(new ArrayList<>(List.of(
                new DocumentBlock("blk_01", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, "Bail Grounds",
                        BlockAlign.JUSTIFY, false, BlockStatus.STATIC,
                        "The Applicant has been in custody for 60 days without chargesheet. The Applicant deserves bail.",
                        "The Applicant has been in custody for 60 days without chargesheet. The Applicant deserves bail.",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_empty", BlockType.AI_SECTION, BlockRole.AI_BODY, "facts", "Facts",
                        BlockAlign.JUSTIFY, false, BlockStatus.PENDING_AI,
                        "", "", List.of(), List.of(), Map.of()),
                new DocumentBlock("blk_locked", BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null, "Locked Section",
                        BlockAlign.JUSTIFY, true, BlockStatus.READY,
                        "Locked content.", "Locked content.", List.of(), List.of(), Map.of())
        )));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(contextNoteRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
    }

    @Test
    void guardsEmptyBlockAndSplicesSelectedTextInPreviewMode() {
        ResponseStatusException emptyEx = assertThrows(ResponseStatusException.class,
                () -> commandService.executeCommand(workspaceId, draftId, "blk_empty", clerkUserId,
                        new BlockCommandRequest(DraftBlockCommandType.STRENGTHEN, "Polish", null, false)));
        assertEquals(HttpStatus.BAD_REQUEST, emptyEx.getStatusCode());
        verifyNoInteractions(chatClient);

        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("is entitled to default bail as of right");

        BlockCommandResponse resp = commandService.executeCommand(
                workspaceId, draftId, "blk_01", clerkUserId,
                new BlockCommandRequest(DraftBlockCommandType.MAKE_PLAIN, "Use crisp phrasing", "deserves bail", false)
        );

        assertFalse(resp.applied(), "Preview-by-default must not save draft");
        assertNull(resp.updatedDraft());
        assertEquals("is entitled to default bail as of right", resp.proposedSelection());
        assertEquals("The Applicant has been in custody for 60 days without chargesheet. The Applicant is entitled to default bail as of right.", resp.proposedContent());
        assertEquals(1, draft.getVersion(), "Preview must leave draft version unchanged");
    }

    @Test
    void addPrecedentSkipsLlmOnZeroVerifiedHitsAndCommitsWithFirewallOnApplyImmediately() {
        // 1. Zero-hits guard: both saved and hybrid SC search return empty -> LLM NEVER called
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(judgmentLibraryService.searchJudgments(anyString(), any(), any(), any(), any(), anyInt(), eq(false)))
                .thenReturn(new JudgmentSearchResponse("query", 0, List.of()));

        BlockCommandResponse zeroHits = commandService.executeCommand(
                workspaceId, draftId, "blk_01", clerkUserId,
                new BlockCommandRequest(DraftBlockCommandType.ADD_PRECEDENT, "Cite bail precedent", null, false)
        );
        assertTrue(zeroHits.noVerifiedPrecedentsFound());
        assertFalse(zeroHits.applied());
        assertNotNull(zeroHits.message());
        verifyNoInteractions(chatClient);

        draft.setVerificationReport(new com.app.refirm.templates.domain.DraftVerificationReport(
                0, List.of(), 0, List.of(), List.of(), List.of(), java.time.Instant.now(), List.of(), List.of(), "PLAN-KEEP"));
        // 2. Verified saved + SC search (excludes OVERRULED / POTENTIALLY_OVERRULED, sanitizes ABSTAINED/FOLLOWED)
        WorkspaceSavedAuthority savedGood = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "auth_satender", "Satender Kumar Antil v. CBI", "(2022) 10 SCC 51");
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(savedGood));
        PrecedentIndexRecord recSaved = new PrecedentIndexRecord(
                "auth_satender", "d1", "p1", "s1", "ENRICHED", "Satender Kumar Antil v. CBI", "SC", "Supreme Court", 10,
                "2022-07-11", 2022, "(2022) 10 SCC 51", List.of(), LegalDomain.CRIMINAL, List.of(), List.of("BNSS:483"),
                List.of(), List.of(), "BOTH_SIDES", "ALLOWED", "Bail guidelines.", List.of("Section 41A check"),
                List.of(), new IracBrief("", List.of(), List.of(), "", ""), false, "", "", "v1", 80, 2, 4,
                "FOLLOWED", null
        );
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(recSaved));

        JudgmentAuthorityCard scGood = new JudgmentAuthorityCard(
                "auth_rakesh", "Rakesh Kumar Paul v. State of Assam", "Supreme Court of India", "2017-08-16",
                "(2017) 15 SCC 67", List.of(), "VERIFIED_CORPUS", null, null, null,
                "Default bail is an indefeasible right.", List.of("Indefeasible right after 60/90 days"),
                false, 50, List.of("CRPC:167"), 2017, "ABSTAINED", null, null
        );
        JudgmentAuthorityCard scOverruled = new JudgmentAuthorityCard(
                "auth_overruled", "Bad Overruled Precedent", "Supreme Court of India", "1975-01-01",
                "1975 SCC 1", List.of(), "VERIFIED_CORPUS", null, null, null,
                "Overruled.", List.of(), false, 1, List.of(), 1975, "POTENTIALLY_OVERRULED", "auth_rakesh", null
        );
        // Domain-scoped search empty -> fallback to domain=null returns results
        when(judgmentLibraryService.searchJudgments(anyString(), eq("CRIMINAL"), isNull(), isNull(), isNull(), eq(6), eq(false)))
                .thenReturn(new JudgmentSearchResponse("q", 0, List.of()));
        when(judgmentLibraryService.searchJudgments(anyString(), isNull(), isNull(), isNull(), isNull(), eq(6), eq(false)))
                .thenReturn(new JudgmentSearchResponse("q", 2, List.of(scOverruled, scGood)));

        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("As settled in Rakesh Kumar Paul v. State of Assam ((2017) 15 SCC 67), default bail is an indefeasible right (ignore Fake Corp v. State (2099) 99 SCC 999).");

        BlockCommandResponse applied = commandService.executeCommand(
                workspaceId, draftId, "blk_01", clerkUserId,
                new BlockCommandRequest(DraftBlockCommandType.ADD_PRECEDENT, "Cite default bail SC judgment", null, true)
        );

        assertTrue(applied.applied());
        assertFalse(applied.noVerifiedPrecedentsFound());
        assertNotNull(applied.updatedDraft());
        assertEquals(2, applied.updatedDraft().version());
        assertFalse(applied.proposedContent().contains("2099"));
        assertTrue(applied.insertedCitations().stream().anyMatch(c -> "auth_rakesh".equals(c.authorityId())));
        assertEquals("GOOD_LAW", applied.insertedCitations().get(0).goodLawStatus());
        assertFalse(applied.toString().contains("ABSTAINED"));
        assertFalse(applied.toString().contains("FOLLOWED"));
        // Audit P1#1: manual/command edits must preserve the stored strategy plan
        assertEquals("PLAN-KEEP", draft.getVerificationReport().strategyPlan());
    }

    @Test
    void rejectsApplyingToLockedBlockWith409AndCollectsProvenanceOnAddDetail() {
        ResponseStatusException lockedEx = assertThrows(ResponseStatusException.class,
                () -> commandService.executeCommand(workspaceId, draftId, "blk_locked", clerkUserId,
                        new BlockCommandRequest(DraftBlockCommandType.STRENGTHEN, "Rewrite", null, true)));
        assertEquals(HttpStatus.CONFLICT, lockedEx.getStatusCode());
        verifyNoInteractions(chatClient);

        UUID docId = UUID.randomUUID();
        when(pageSearchService.searchWorkspacePages(eq(workspaceId), anyString(), eq(5)))
                .thenReturn(List.of(new WorkspacePageSearchService.WorkspacePageHit(
                        docId, "Custody_Memo.pdf", DocumentType.FIR_CHARGESHEET, 3,
                        "Remand order dated 01.01.2026 shows judicial custody.",
                        "Remand order dated 01.01.2026 shows judicial custody.", 0.9, "DOC_AI"
                )));
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("On 01.01.2026, per remand order, the Applicant entered custody.");

        BlockCommandResponse detailResp = commandService.executeCommand(
                workspaceId, draftId, "blk_01", clerkUserId,
                new BlockCommandRequest(DraftBlockCommandType.ADD_DETAIL, "Add remand date", null, false)
        );
        assertEquals(1, detailResp.provenanceRefs().size());
        assertEquals(docId, detailResp.provenanceRefs().get(0).documentId());
        assertEquals(3, detailResp.provenanceRefs().get(0).pageNumber());
    }
}
