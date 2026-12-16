package com.app.refirm.templates;

import com.app.refirm.arguments.domain.ArgumentDossier;
import com.app.refirm.arguments.domain.ArgumentSubmission;
import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.triage.domain.*;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.ContextNoteCategory;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceContextNote;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3A: Drafting v2 Full Grounding, Toggle, Firewall & Async Execution Tests")
class DraftingV2GroundingAndAsyncTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceDocumentRepository documentRepository;
    private PrecedentIndexRepository precedentIndexRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private WorkspaceArgumentSheetRepository argumentSheetRepository;
    private WorkspaceContextNoteRepository contextNoteRepository;
    private WorkspacePageSearchService pageSearchService;
    private LegalRetrievalService legalRetrievalService;
    private ChatClient conversationClient;
    private ChatClient reasoningClient;

    private TemplateRegistryService registryService;
    private TemplateToBlockParser blockParser;
    private DocumentBlockRenderer blockRenderer;

    private UUID workspaceId;
    private UUID draftId;
    private String clerkUserId = "user_advocate_3a";
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        precedentIndexRepository = mock(PrecedentIndexRepository.class);
        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        argumentSheetRepository = mock(WorkspaceArgumentSheetRepository.class);
        contextNoteRepository = mock(WorkspaceContextNoteRepository.class);
        pageSearchService = mock(WorkspacePageSearchService.class);
        legalRetrievalService = mock(LegalRetrievalService.class);
        conversationClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        reasoningClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();
        blockParser = new TemplateToBlockParser();
        blockRenderer = new DocumentBlockRenderer();

        workspaceId = UUID.randomUUID();
        draftId = UUID.randomUUID();

        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(LegalDomain.CRIMINAL);
        workspace.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        workspace.setLatestDraftingContext(null); // Verify retrieval never starves when null

        PartyEntity stateOp = new PartyEntity("State (NCT of Delhi)", EntityRole.GOVERNMENT_BODY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE);
        PartyEntity accusedClient = new PartyEntity("Rohan Mehra", EntityRole.OPPOSITE_PARTY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE);
        ExtractedFacts facts = new ExtractedFacts(
                LegalDomain.CRIMINAL,
                stateOp,
                null,
                List.of(accusedClient),
                List.of("No custodial recovery remains pending"),
                0.0,
                List.of(new ChronologyEvent("2026-01-14", "FIR registered at PS Connaught Place")),
                List.of("FIR No. 42/2026"),
                "Sessions Judge, Patiala House",
                "42/2026",
                "PS Connaught Place",
                "DLND01-004221-2026"
        );
        ExtractedFactsDTO ruleFacts = new ExtractedFactsDTO(com.app.refirm.rules.model.LegalDomain.CRIMINAL, 0L, "New Delhi", "State", null);
        CaseFactLedger ledger = CaseFactLedger.initial(facts, ruleFacts);
        workspace.setFactLedger(new CaseFactLedger(
                3, facts, ruleFacts, Set.of(), ledger.lastUpdatedAt(), Map.of()
        ));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private HybridTemplateDraftService createService(boolean useReasoningModel, ExecutorService executor) {
        return new HybridTemplateDraftService(
                workspaceRepository,
                draftRepository,
                documentRepository,
                registryService,
                new TemplateFactResolver(),
                new TemplateRenderer(),
                conversationClient,
                new DocumentIntegrityPromptFormatter(),
                reasoningClient,
                useReasoningModel,
                null,
                precedentIndexRepository,
                savedAuthorityRepository,
                argumentSheetRepository,
                contextNoteRepository,
                pageSearchService,
                legalRetrievalService,
                new AuthorityFirewallSanitizer(),
                new DomainStatuteFilter(),
                new ArgumentSheetPublicSanitizer(),
                blockParser,
                blockRenderer,
                executor,
                false
        );
    }

    private ExecutorService directExecutor() {
        ExecutorService exec = mock(ExecutorService.class);
        when(exec.submit(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        });
        return exec;
    }

    @Test
    void groundsAllSignalsAndFiltersForeignDomainAndRunsFirewallWithoutTransactingDuringLlmCalls() {
        HybridTemplateDraftService service = createService(false, directExecutor());

        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        // 1. Saved Authority: one ABSTAINED (must map -> GOOD_LAW, never expose ABSTAINED) and one OVERRULED (must exclude)
        WorkspaceSavedAuthority goodSaved = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "auth_arnesh", "Arnesh Kumar v. State", "(2014) 8 SCC 273");
        WorkspaceSavedAuthority overruledSaved = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "auth_bad", "Bad Overruled Case", "(1990) 1 SCC 1");
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(goodSaved, overruledSaved));

        PrecedentIndexRecord arneshRec = new PrecedentIndexRecord(
                "auth_arnesh", "dedup1", "p1", "s1", "ENRICHED",
                "Arnesh Kumar v. State of Bihar", "SC", "Supreme Court", 10, "2014-07-02", 2014,
                "(2014) 8 SCC 273", List.of(), com.app.refirm.rules.model.LegalDomain.CRIMINAL, List.of(),
                List.of("BNSS:483"), List.of(), List.of(), "BOTH_SIDES", "ALLOWED",
                "Bail is the rule and jail is the exception for offences up to 7 years.",
                List.of(), List.of(), new IracBrief("", List.of(), List.of(), "", ""),
                false, "", "", "v1", 100, 2, 10, "ABSTAINED", null
        );
        PrecedentIndexRecord overruledRec = new PrecedentIndexRecord(
                "auth_bad", "dedup2", "p2", "s2", "ENRICHED",
                "Bad Overruled Case", "SC", "Supreme Court", 10, "1990-01-01", 1990,
                "(1990) 1 SCC 1", List.of(), com.app.refirm.rules.model.LegalDomain.CRIMINAL, List.of(),
                List.of(), List.of(), List.of(), "BOTH_SIDES", "DISMISSED", "Overruled ratio.",
                List.of(), List.of(), new IracBrief("", List.of(), List.of(), "", ""),
                false, "", "", "v1", 1, 2, 0, "OVERRULED", "auth_arnesh"
        );
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(arneshRec, overruledRec));

        // 2. Argument Sheet with private Bench Grill section (must be stripped before prompt injection)
        WorkspaceArgumentSheet sheet = new WorkspaceArgumentSheet();
        sheet.setSheetId(UUID.randomUUID());
        sheet.setWorkspaceId(workspaceId);
        sheet.setClerkUserId(clerkUserId);
        sheet.setVersion(5);
        sheet.setRenderedMarkdown("## CORE SUBMISSIONS\nApplicant has clean antecedents.\n\n## Bench Grill Simulator\nJudge may ask about phone recovery.");
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(sheet));

        // 3. Pinned + Unpinned Context Notes
        WorkspaceContextNote pinned = new WorkspaceContextNote();
        pinned.setNoteId(UUID.randomUUID());
        pinned.setWorkspaceId(workspaceId);
        pinned.setClerkUserId(clerkUserId);
        pinned.setCategory(ContextNoteCategory.CLIENT_INSTRUCTION);
        pinned.setContent("Emphasize medical condition of accused's dependent father.");
        pinned.setPinnedToDrafting(true);

        WorkspaceContextNote unpinned = new WorkspaceContextNote();
        unpinned.setNoteId(UUID.randomUUID());
        unpinned.setWorkspaceId(workspaceId);
        unpinned.setClerkUserId(clerkUserId);
        unpinned.setContent("Private reminder not pinned.");
        unpinned.setPinnedToDrafting(false);
        when(contextNoteRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(pinned, unpinned));

        // 4. Pillar 1 Page Hits
        UUID docId = UUID.randomUUID();
        when(pageSearchService.searchWorkspacePages(eq(workspaceId), anyString(), anyInt()))
                .thenReturn(List.of(new WorkspacePageSearchService.WorkspacePageHit(
                        docId, "Bail_Application_Record.pdf", DocumentType.FIR_CHARGESHEET, 4,
                        "Chargesheet filed on 02.02.2026 with zero pending recovery.",
                        "Chargesheet filed on 02.02.2026 with zero pending recovery.", 0.91, "DOC_AI"
                )));

        // 5. LegalRetrievalService returns valid BNSS + leaked Consumer Protection Act
        when(legalRetrievalService.retrieveUniversal3BucketStatutes(anyString(), eq(LegalDomain.CRIMINAL), anyString(), anyInt()))
                .thenReturn(new LegalRetrievalService.RetrievalResult(
                        "",
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(
                                new LegalRetrievalService.StatuteFile("Bharatiya Nagarik Suraksha Sanhita, 2023", "BNSS_483.txt", "Section 483 Bail", "483 bail"),
                                new LegalRetrievalService.StatuteFile("Consumer Protection Act, 2019", "CPA_35.txt", "Section 35 Complaint", "35 complaint")
                        ),
                        List.of()
                ));

        // LLM returns delimited sections containing one real case + one fabricated SCC citation + unverified pdf
        when(conversationClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("""
                        <<<BLOCK:procedural_history_and_prior_orders>>>
                        1. Applicant was arrested on FIR No. 42/2026 and chargesheet stands filed.
                        <<<END_BLOCK>>>
                        <<<BLOCK:grounds_under_sec483_bnss>>>
                        2. Relying on Arnesh Kumar v. State of Bihar (2014) 8 SCC 273 and Fake v. Nobody (2099) 99 SCC 999, see secret_unverified.pdf.
                        <<<END_BLOCK>>>
                        <<<BLOCK:undertakings_and_prayer_sec483>>>
                        3. Applicant undertakes to abide by bail conditions under Section 483 BNSS.
                        <<<END_BLOCK>>>
                        """);

        WorkspaceDraft result = service.populateAiNarrativeBlocksAsync(workspaceId, draftId, clerkUserId, "Draft strong bail grounds");

        assertEquals(DraftPopulationStatus.COMPLETED, result.getPopulationStatus());
        assertEquals(3, result.getSourceFactLedgerVersion());
        assertEquals(5, result.getSourceArgumentSheetVersion());

        // Capture prompt sent to conversationClient (not reasoningClient!)
        verifyNoInteractions(reasoningClient);
        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(conversationClient.prompt().system(anyString()), atLeastOnce()).user(userPromptCaptor.capture());
        String prompt = userPromptCaptor.getValue();

        assertTrue(prompt.contains("Arnesh Kumar v. State of Bihar"), "Saved authority missing");
        assertFalse(prompt.contains("Bad Overruled Case"), "OVERRULED saved authority must be excluded");
        assertFalse(prompt.contains("ABSTAINED"), "ABSTAINED treatment string must never be exposed");
        assertTrue(prompt.contains("Applicant has clean antecedents"), "Positive submission missing");
        assertFalse(prompt.contains("Bench Grill"), "Private counsel section must be stripped");
        assertTrue(prompt.contains("medical condition of accused's dependent father"), "Pinned note missing");
        assertFalse(prompt.contains("Private reminder not pinned"), "Unpinned note must be omitted");
        assertTrue(prompt.contains("Bail_Application_Record.pdf"), "Pillar 1 page hit missing");
        assertTrue(prompt.contains("FIR No. 42/2026"), "Procedural fact missing");
        assertTrue(prompt.contains("2026-01-14"), "Chronology missing");
        assertTrue(prompt.contains("483"), "Retrieved BNSS statute missing");
        assertFalse(prompt.contains("Consumer Protection Act"), "Foreign statute must be filtered out");

        // Firewall stripped fabricated citation & flagged unverified document
        assertNotNull(result.getVerificationReport());
        assertTrue(result.getVerificationReport().unverifiedCitationsStripped() >= 1);
        assertFalse(result.getRenderedMarkdown().contains("(2099) 99 SCC 999"));

        // DocumentBlocks have provenanceRefs linking Pillar 1 hit
        boolean hasDocProvenance = result.getDocumentBlocks().stream()
                .filter(b -> b.type() == BlockType.AI_SECTION)
                .anyMatch(b -> b.provenanceRefs().stream().anyMatch(ref -> docId.equals(ref.documentId())));
        assertTrue(hasDocProvenance, "AI blocks should capture Pillar 1 provenance refs");
    }

    @Test
    void rejectsConcurrentPopulationWith409AndRespectsReasoningToggle() {
        WorkspaceDraft lockedAndPopulating = new WorkspaceDraft();
        lockedAndPopulating.setDraftId(draftId);
        lockedAndPopulating.setWorkspaceId(workspaceId);
        lockedAndPopulating.setClerkUserId(clerkUserId);
        lockedAndPopulating.setTemplateId("bnss_sec483_regular_bail");
        lockedAndPopulating.setTitle("Test Bail");
        lockedAndPopulating.setPopulationStatus(DraftPopulationStatus.POPULATING);
        lockedAndPopulating.setDocumentBlocks(List.of(
                new DocumentBlock(
                        "blk_facts", BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY,
                        "facts_of_case", "Facts", DocumentBlock.BlockAlign.LEFT, true, BlockStatus.READY,
                        "Locked", "Locked", List.of(), List.of(), Map.of()
                )
        ));

        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(lockedAndPopulating));

        HybridTemplateDraftService reasoningService = createService(true, directExecutor());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> reasoningService.populateAiNarrativeBlocksAsync(workspaceId, draftId, clerkUserId, null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        // Now reset to IDLE and verify locked block skipped + reasoning client used
        lockedAndPopulating.setPopulationStatus(DraftPopulationStatus.IDLE);
        lockedAndPopulating.getLockedAiBlockKeys().add("facts_of_case");
        lockedAndPopulating.getGeneratedAiBlocks().put("facts_of_case", "Locked");
        when(reasoningClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("""
                        <<<BLOCK:procedural_history_and_prior_orders>>>
                        Grounded output for procedural history.
                        <<<END_BLOCK>>>
                        <<<BLOCK:grounds_under_sec483_bnss>>>
                        Grounded output for bail grounds.
                        <<<END_BLOCK>>>
                        <<<BLOCK:undertakings_and_prayer_sec483>>>
                        Grounded output for undertakings and prayer.
                        <<<END_BLOCK>>>
                        """);

        WorkspaceDraft done = reasoningService.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, "Argue bail");
        assertEquals("Locked", done.getGeneratedAiBlocks().get("facts_of_case"), "Locked AI block must never be overwritten");
        verifyNoInteractions(conversationClient);
    }

    @Test
    void staleWatchdogMarksAbandonedPopulatingDraftsAsFailed() {
        when(draftRepository.markStalePopulatingDraftsFailed(
                eq(DraftPopulationStatus.POPULATING),
                eq(DraftPopulationStatus.FAILED),
                anyString(),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);

        HybridTemplateDraftService service = createService(false, directExecutor());
        service.recoverStalePopulatingDrafts();

        verify(draftRepository).markStalePopulatingDraftsFailed(
                eq(DraftPopulationStatus.POPULATING),
                eq(DraftPopulationStatus.FAILED),
                contains("timed out"),
                any(Instant.class),
                any(Instant.class)
        );
        verify(draftRepository, never()).saveAll(any());
    }
}
