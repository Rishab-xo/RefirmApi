package com.app.refirm.arguments;

import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.arguments.service.ArgumentMarkdownRenderer;
import com.app.refirm.arguments.service.ArgumentPrepService;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.PrecedentAuthorityProvider;
import com.app.refirm.arguments.service.WorkspaceUploadedPrecedentProvider;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.CorpusPrecedentRegistryService;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.ContextNoteCategory;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.domain.StructuredDocumentSummary;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceContextNote;
import com.app.refirm.workspace.entity.WorkspaceDocument;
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

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3A: ArgumentPrepService & WorkspaceUploadedPrecedentProvider Wiring Gap Tests")
class ArgumentPrepWiringGapTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceArgumentSheetRepository argumentSheetRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private PrecedentIndexRepository precedentIndexRepository;
    private WorkspacePageSearchService pageSearchService;
    private WorkspaceContextNoteRepository contextNoteRepository;
    private LegalRetrievalService legalRetrievalService;
    private ChatClient chatClient;

    private UUID workspaceId;
    private String clerkUserId = "user_arg_gap";
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        argumentSheetRepository = mock(WorkspaceArgumentSheetRepository.class);
        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        precedentIndexRepository = mock(PrecedentIndexRepository.class);
        pageSearchService = mock(WorkspacePageSearchService.class);
        contextNoteRepository = mock(WorkspaceContextNoteRepository.class);
        legalRetrievalService = mock(LegalRetrievalService.class);
        chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        workspaceId = UUID.randomUUID();
        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setTitle("State v. Vikram — Bail Application");
        workspace.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CRIMINAL);
        workspace.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
    }

    @Test
    void priority0SavedAuthoritiesHydratedInBatchExcludingOverruledAndAbstainedStrings() {
        PariMateriaCrosswalkService crosswalkService = new PariMateriaCrosswalkService(new ObjectMapper());
        crosswalkService.init();
        WorkspaceUploadedPrecedentProvider provider = new WorkspaceUploadedPrecedentProvider(
                documentRepository,
                mock(CorpusPrecedentRegistryService.class),
                precedentIndexRepository,
                crosswalkService,
                null,
                savedAuthorityRepository
        );

        WorkspaceSavedAuthority good = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "auth_1", "Satender Kumar Antil v. CBI", "(2022) 10 SCC 51");
        WorkspaceSavedAuthority bad = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "auth_2", "Overruled Precedent", "(1970) 1 SCC 1");
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(good, bad));

        PrecedentIndexRecord recGood = new PrecedentIndexRecord(
                "auth_1", "d1", "p1", "s1", "ENRICHED", "Satender Kumar Antil v. CBI", "SC", "Supreme Court", 10,
                "2022-07-11", 2022, "(2022) 10 SCC 51", List.of(), LegalDomain.CRIMINAL, List.of(), List.of("BNSS:483"),
                List.of(), List.of(), "BOTH_SIDES", "ALLOWED", "Guidelines for bail compliance.", List.of("Mandates Sec 41A compliance"),
                List.of(), new IracBrief("", List.of(), List.of(), "", ""), false, "", "", "v1", 90, 2, 5,
                "FOLLOWED", null
        );
        PrecedentIndexRecord recOverruled = new PrecedentIndexRecord(
                "auth_2", "d2", "p2", "s2", "ENRICHED", "Overruled Precedent", "SC", "Supreme Court", 10,
                "1970-01-01", 1970, "(1970) 1 SCC 1", List.of(), LegalDomain.CRIMINAL, List.of(), List.of(),
                List.of(), List.of(), "BOTH_SIDES", "DISMISSED", "Overruled.", List.of(),
                List.of(), new IracBrief("", List.of(), List.of(), "", ""), false, "", "", "v1", 1, 2, 0,
                "OVERRULED", "auth_1"
        );
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(recGood, recOverruled));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(precedentIndexRepository.searchPrecedents(any())).thenReturn(List.of());

        List<VerifiedPrecedentAuthority> result = provider.resolveVerifiedPrecedents(workspace, "regular bail", List.of("BNSS:483"), false);

        assertEquals(1, result.size());
        VerifiedPrecedentAuthority auth = result.get(0);
        assertEquals("SAVED_AUTHORITY", auth.sourceType());
        assertTrue(auth.caseTitleAndCitation().contains("Satender Kumar Antil"));
        assertTrue(auth.ratioSummary().contains("GOOD_LAW"));
        assertFalse(auth.ratioSummary().contains("FOLLOWED"), "FOLLOWED treatment string must be normalized to GOOD_LAW");
        assertFalse(auth.ratioSummary().contains("ABSTAINED"));
    }

    @Test
    void argumentPrepInjectsPageSearchNotesInProperCacheBlocksAndAppliesDomainFilter() {
        StatutePin leakedConsumerPin = new StatutePin("Consumer Protection Act, 2019", "35", "Complaint before District Commission");
        StatutePin validBnssPin = new StatutePin("Bharatiya Nagarik Suraksha Sanhita, 2023", "483", "Bail before High Court/Session");
        workspace.setLatestDraftingContext(new DraftingContext("Regular bail", null, List.of(leakedConsumerPin, validBnssPin), null));

        WorkspaceContextNote pinnedNote = new WorkspaceContextNote();
        pinnedNote.setNoteId(UUID.randomUUID());
        pinnedNote.setWorkspaceId(workspaceId);
        pinnedNote.setClerkUserId(clerkUserId);
        pinnedNote.setCategory(ContextNoteCategory.COURT_OBSERVATION);
        pinnedNote.setContent("Judge noted prosecution failed to produce CCTV DVR.");
        pinnedNote.setPinnedToDrafting(true);

        when(contextNoteRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(pinnedNote));
        when(pageSearchService.searchWorkspacePages(eq(workspaceId), anyString(), eq(5)))
                .thenReturn(List.of(new WorkspacePageSearchService.WorkspacePageHit(
                        UUID.randomUUID(), "Seizure_Memo.pdf", DocumentType.EVIDENCE_OTHER, 2,
                        "No DVR was seized on 10.01.2026 per panchnama.",
                        "No DVR was seized on 10.01.2026 per panchnama.", 0.88, "DOC_AI"
                )));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(argumentSheetRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(legalRetrievalService.retrieveUniversal3BucketStatutes(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new LegalRetrievalService.RetrievalResult("", List.of(), List.of(), List.of(), List.of(), List.of()));
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("## Bail Submissions\n1. Prosecution failed to seize CCTV DVR under BNSS Section 483.");

        PrecedentAuthorityProvider precedentProvider = mock(PrecedentAuthorityProvider.class);
        when(precedentProvider.resolveVerifiedPrecedents(any(), any(), anyCollection(), anyBoolean())).thenReturn(List.of());

        ArgumentPrepService service = new ArgumentPrepService(
                workspaceRepository,
                documentRepository,
                argumentSheetRepository,
                precedentProvider,
                new AuthorityFirewallSanitizer(),
                new ArgumentMarkdownRenderer(),
                chatClient,
                new ObjectMapper(),
                legalRetrievalService,
                new DocumentIntegrityPromptFormatter(),
                pageSearchService,
                contextNoteRepository,
                new DomainStatuteFilter()
        );

        service.generateArgumentSheet(workspaceId, clerkUserId, PartyPerspective.OPPOSITE_PARTY_RESPONDENT, "Argue regular bail on missing DVR");

        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(chatClient.prompt().system(anyString()), atLeastOnce()).user(userPromptCaptor.capture());
        String prompt = userPromptCaptor.getValue();

        int notesIdx = prompt.indexOf("PINNED LAWYER CONTEXT NOTES");
        int dynamicIdx = prompt.indexOf("REPRESENTATION POSTURE");
        int pageHitsIdx = prompt.indexOf("RELEVANT UPLOADED DOCUMENT PAGES");

        assertTrue(notesIdx > 0, "Pinned context notes missing from Block 1");
        assertTrue(notesIdx < dynamicIdx, "Pinned notes must sit in semi-static Block 1 before Block 2");
        assertTrue(pageHitsIdx > dynamicIdx, "Page search hits must sit in dynamic Block 2 before current instruction");
        assertTrue(prompt.contains("No DVR was seized on 10.01.2026"));
        assertTrue(prompt.contains("Judge noted prosecution failed to produce CCTV DVR"));
        assertTrue(prompt.contains("483"), "BNSS 483 must stay");
        assertFalse(prompt.contains("Consumer Protection Act"), "Leaked Consumer Protection Act must be stripped by DomainStatuteFilter");

        // Also check executiveGist fallback when standaloneNewScenario == false and pageSearch empty
        when(pageSearchService.searchWorkspacePages(eq(workspaceId), anyString(), eq(5))).thenReturn(List.of());
        WorkspaceDocument docWithGist = new WorkspaceDocument();
        docWithGist.setDocumentId(UUID.randomUUID());
        docWithGist.setFileName("Chargesheet.pdf");
        docWithGist.setStructuredSummary(new StructuredDocumentSummary(DocumentType.FIR_CHARGESHEET, "Chargesheet", "Final report omits CCTV seizure.", List.of(), List.of(), List.of(), null));

        StringBuilder fallbackPrompt = service.buildTerraGroundedUserPrompt(
                workspace, PartyPerspective.OPPOSITE_PARTY_RESPONDENT, List.of(validBnssPin), List.of(),
                List.of(docWithGist), List.of(), "Argue bail", null, false
        );
        assertTrue(fallbackPrompt.toString().contains("RELEVANT UPLOADED DOCUMENT SUMMARIES"));
        assertTrue(fallbackPrompt.toString().contains("Final report omits CCTV seizure."));
    }
}
