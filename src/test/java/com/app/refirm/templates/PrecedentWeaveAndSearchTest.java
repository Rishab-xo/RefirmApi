package com.app.refirm.templates;

import com.app.refirm.arguments.domain.DraftingFilingPosture;
import com.app.refirm.arguments.domain.DraftingPrecedentResolution;
import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer.FirewallAuditResult;
import com.app.refirm.arguments.service.PrecedentAuthorityProvider;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.core.service.LegalRetrievalService.RetrievalResult;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.domain.PrecedentSearchCriteria;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.templates.controller.PrecedentWeaveController;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.CounselCitationInput;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinPrecedentRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinPrecedentResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinnedPrecedentDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PrecedentSearchHitDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.RecommendedPrecedentDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeaveMode;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsApplyRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsApplyResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsPreviewRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsPreviewResponse;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.DraftHealthService;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.PrecedentWorkspaceSearchAndRecommendService;
import com.app.refirm.templates.service.SurgicalPrecedentWeaveService;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DisplayName("Precedent Search, Recommend, Two-State Default & Surgical Weave Tests")
class PrecedentWeaveAndSearchTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private PrecedentIndexRepository precedentIndexRepository;
    private PrecedentAuthorityProvider precedentAuthorityProvider;
    private LegalRetrievalService legalRetrievalService;
    private WorkspacePageSearchService pageSearchService;
    private TemplateRegistryService registryService;
    private ChatClient conversationClient;
    private ChatClient reasoningClient;
    private PrecedentWorkspaceSearchAndRecommendService searchAndRecommendService;
    private SurgicalPrecedentWeaveService surgicalWeaveService;
    private DraftHealthService draftHealthService;
    private MockMvc mockMvc;

    private final UUID workspaceId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final String clerkUserId = "adv_weave_user";
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        precedentIndexRepository = mock(PrecedentIndexRepository.class);
        precedentAuthorityProvider = mock(PrecedentAuthorityProvider.class);
        legalRetrievalService = mock(LegalRetrievalService.class);
        pageSearchService = mock(WorkspacePageSearchService.class);
        conversationClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        reasoningClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();

        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setTitle("Fakeer Muhammad v. State of Punjab");
        workspace.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CRIMINAL);
        workspace.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        workspace.setFactLedger(CaseFactLedger.initial(
                new ExtractedFacts(
                        com.app.refirm.triage.domain.LegalDomain.CRIMINAL,
                        new PartyEntity("Fakeer Muhammad", EntityRole.UNKNOWN, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                        null,
                        List.of(new PartyEntity("State of Punjab", EntityRole.GOVERNMENT_BODY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                        List.of("Anticipatory bail u/s 482 BNSS"),
                        0.0,
                        List.of(),
                        List.of("CRM-M-1015-2025"),
                        "High Court of Punjab and Haryana",
                        null,
                        null,
                        null
                ),
                null
        ));
        workspace.setLatestDraftingContext(new DraftingContext(
                "Bail u/s 482 BNSS",
                null,
                List.of(new StatutePin("BNSS", "482", "Anticipatory Bail")),
                null
        ));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId))
                .thenReturn(Optional.of(workspace));
        when(workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId))
                .thenReturn(Optional.of(workspace));
        when(workspaceRepository.save(any(LegalWorkspace.class))).thenAnswer(inv -> inv.getArgument(0));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
                workspaceId, clerkUserId)).thenReturn(List.of());

        draftHealthService = new DraftHealthService(
                workspaceRepository,
                draftRepository,
                null,
                savedAuthorityRepository,
                precedentIndexRepository,
                registryService,
                null
        );

        searchAndRecommendService = new PrecedentWorkspaceSearchAndRecommendService(
                precedentIndexRepository,
                null,
                workspaceRepository,
                draftRepository,
                savedAuthorityRepository,
                legalRetrievalService,
                null,
                new DomainStatuteFilter()
        );

        surgicalWeaveService = new SurgicalPrecedentWeaveService(
                workspaceRepository,
                draftRepository,
                documentRepository,
                savedAuthorityRepository,
                precedentIndexRepository,
                null,
                searchAndRecommendService,
                registryService,
                new DocumentBlockRenderer(),
                new AuthorityFirewallSanitizer(),
                draftHealthService,
                conversationClient,
                reasoningClient,
                true,
                null
        );

        mockMvc = MockMvcBuilders.standaloneSetup(
                new PrecedentWeaveController(searchAndRecommendService, surgicalWeaveService)
        ).build();

        // Controller identity comes only from the authenticated principal (no header fallback).
        authenticateAs(clerkUserId);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private PrecedentIndexRecord buildScRecord(String id, String title, String primaryCit, List<String> equivs, String posture, String ratio) {
        return new PrecedentIndexRecord(
                id, "key-" + id, "pq-" + id, "0001", "IRAC_COMPLETE",
                title, "SC", "Supreme Court of India", 10,
                "2020-01-29", 2020, primaryCit, equivs,
                LegalDomain.CRIMINAL, List.of(), List.of("BNSS:482"), List.of("anticipatory-bail"),
                List.of("bail"), posture, "ALLOWED", ratio,
                List.of(ratio), List.of("anticipatory bail"),
                new IracBrief("Anticipatory bail duration", List.of("BNSS 482"), List.of("Article 21"), ratio, "Allowed"),
                true, "", "", "sc-v1.0", 50, 5, 10, "GOOD_LAW", null
        );
    }

    private WorkspaceDraft buildDraftWithBlocks(String groundsText, String prayerText, List<String> readyToWeaveIds, String strategyPlan) {
        List<DocumentBlock> blocks = List.of(
                new DocumentBlock("facts", BlockType.AI_SECTION, BlockRole.AI_BODY, "FACTS", "STATEMENT OF FACTS",
                        BlockAlign.JUSTIFY, false, BlockStatus.READY, "1. Petitioner was falsely implicated.", "1. Petitioner was falsely implicated.",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("grounds", BlockType.AI_SECTION, BlockRole.AI_BODY, "GROUNDS", "GROUNDS",
                        BlockAlign.JUSTIFY, false, BlockStatus.READY, groundsText, groundsText,
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("prayer", BlockType.AI_SECTION, BlockRole.AI_BODY, "PRAYER", "PRAYER",
                        BlockAlign.JUSTIFY, false, BlockStatus.READY, prayerText, prayerText,
                        List.of(), List.of(), Map.of())
        );
        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTemplateId("bnss_sec482_anticipatory_bail");
        draft.setTitle("Anticipatory Bail Petition");
        draft.setVersion(1);
        draft.setPopulationStatus(DraftPopulationStatus.IDLE);
        draft.setDocumentBlocks(blocks);
        draft.setRenderedMarkdown(groundsText + "\n\n" + prayerText);
        draft.setGeneratedAiBlocks(new LinkedHashMap<>(Map.of("FACTS", "1. Petitioner was falsely implicated.", "GROUNDS", groundsText, "PRAYER", prayerText)));
        draft.setVerificationReport(new DraftVerificationReport(
                0, List.of(), 0, List.of(), List.of(), List.of(), Instant.now(),
                List.of(), List.of(), strategyPlan, readyToWeaveIds
        ));
        return draft;
    }

    @Test
    @DisplayName("1. Fast Search: rejects < 2 chars (400), caps limit at 15, and hits fast SQL repo without LLM")
    void fastSearchValidatesInputAndCapsLimit() throws Exception {
        PrecedentIndexRecord rec = buildScRecord(
                "sc_sushila",
                "Sushila Aggarwal v. State (NCT of Delhi)",
                "[2020] 2 S.C.R. 1",
                List.of("2020 INSC 106", "(2020) 5 SCC 1"),
                "CLAIMANT_PETITIONER",
                "Protection granted under Section 438 CrPC / 482 BNSS need not be limited to a fixed period."
        );
        when(precedentIndexRepository.searchByCaseTitleOrCitationFast("Sushila", 15))
                .thenReturn(List.of(rec));

        mockMvc.perform(get("/api/precedents/search").param("q", "a"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/precedents/search").param("q", "Sushila").param("limit", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("sc_sushila"))
                .andExpect(jsonPath("$[0].neutralCitation").value("2020 INSC 106"))
                .andExpect(jsonPath("$[0].reportedCitation").value("[2020] 2 S.C.R. 1"))
                .andExpect(jsonPath("$[0].sourceType").value("SC_VERIFIED"));

        verify(precedentIndexRepository).searchByCaseTitleOrCitationFast("Sushila", 15);
        verifyNoInteractions(conversationClient, reasoningClient);
    }

    @Test
    @DisplayName("2. Matter Recommendations & Pin/Unpin: ranks pure SQL results with postureTag, pins custom COUNSEL_SUPPLIED citation in JSONB queue")
    void matterRecommendationsAndCounselPinWorkZeroMigration() throws Exception {
        PrecedentIndexRecord supporting = buildScRecord(
                "sc_sibbia",
                "Gurbaksh Singh Sibbia v. State of Punjab",
                "(1980) 2 SCC 565",
                List.of("1980 INSC 68"),
                "CLAIMANT_PETITIONER",
                "Discretion u/s 438 CrPC must not be fettered by unwritten restrictions."
        );
        PrecedentIndexRecord distinguish = buildScRecord(
                "sc_srikant",
                "Srikant Upadhyay v. State of Bihar",
                "2024 INSC 202",
                List.of(),
                "OPPOSITE_PARTY_RESPONDENT",
                "Proclaimed offender under s.82 CrPC ordinarily not entitled to anticipatory bail."
        );

        WorkspaceDraft draft = buildDraftWithBlocks(
                "1. Gurbaksh Singh Sibbia v. State of Punjab, (1980) 2 SCC 565 applies cleanly.",
                "PRAYER: Grant bail.",
                List.of(),
                "Case strategy intact"
        );
        draft.setVerificationReport(new DraftVerificationReport(
                0, List.of(), 0, List.of(), List.of("sc_sibbia"), List.of(), Instant.now(),
                List.of(), List.of(), "Case strategy intact", List.of()
        ));

        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(legalRetrievalService.retrieveUniversal3BucketStatutes(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new RetrievalResult("BNSS 482", List.of(), List.of("BNSS"), List.of(), List.of(), List.of()));
        when(precedentIndexRepository.searchPrecedents(any(PrecedentSearchCriteria.class)))
                .thenReturn(List.of(supporting, distinguish));

        List<RecommendedPrecedentDTO> recs = searchAndRecommendService.recommendForWorkspace(workspaceId, draftId, clerkUserId, 8);
        assertEquals(2, recs.size());
        assertEquals("SUPPORTS_CLIENT", recs.get(0).postureTag());
        assertTrue(recs.get(0).alreadyCitedInDraft());
        assertEquals("DISTINGUISH", recs.get(1).postureTag());
        assertFalse(recs.get(1).alreadyCitedInDraft());
        verifyNoInteractions(conversationClient, reasoningClient);

        // Pin a custom COUNSEL_SUPPLIED citation with draftId queue
        PinPrecedentRequest pinReq = new PinPrecedentRequest(
                null,
                "Harpreet Singh v. State of Punjab",
                "2025 LiveLaw (PH) 118",
                "Custodial interrogation unnecessary where documentary recovery is complete.",
                draftId
        );
        when(savedAuthorityRepository.existsByWorkspaceIdAndAuthorityIdAndClerkUserId(eq(workspaceId), anyString(), eq(clerkUserId)))
                .thenReturn(false);

        PinPrecedentResponse pinRes = searchAndRecommendService.pinPrecedent(workspaceId, clerkUserId, pinReq);
        assertTrue(pinRes.pinned());
        assertEquals("COUNSEL_SUPPLIED", pinRes.sourceType());
        assertTrue(pinRes.authorityId().startsWith("counsel:"));
        assertTrue(pinRes.readyToWeaveAuthorityIds().contains(pinRes.authorityId()));
        assertTrue(workspace.getLatestDraftingContext().counselAuthorityRatios().containsKey(pinRes.authorityId()));

        // Verify unpin clears queue and saved authority
        WorkspaceSavedAuthority savedEntity = new WorkspaceSavedAuthority(
                workspaceId, clerkUserId, pinRes.authorityId(), pinRes.caseTitle(), pinRes.citation());
        when(savedAuthorityRepository.findByWorkspaceIdAndAuthorityIdAndClerkUserId(workspaceId, pinRes.authorityId(), clerkUserId))
                .thenReturn(Optional.of(savedEntity));
        searchAndRecommendService.unpinPrecedent(workspaceId, clerkUserId, pinRes.authorityId(), draftId);
        verify(savedAuthorityRepository).delete(savedEntity);
        assertFalse(draft.getVerificationReport().readyToWeaveAuthorityIds().contains(pinRes.authorityId()));
        assertFalse(workspace.getLatestDraftingContext().counselAuthorityRatios().containsKey(pinRes.authorityId()));
    }

    @Test
    @DisplayName("3. Two-State Initial Drafting Default & AuthorityFirewallSanitizer COUNSEL_SUPPLIED tolerance")
    void twoStateDefaultAndCounselSuppliedFirewallWorkCleanly() {
        VerifiedPrecedentAuthority p0Pinned = new VerifiedPrecedentAuthority(
                "sc_sushila",
                "Sushila Aggarwal v. State (NCT of Delhi) ([2020] 2 S.C.R. 1)",
                List.of("Protection u/s 438 CrPC not time-bound"),
                "Constitution Bench ruling",
                "PINNED"
        );
        VerifiedPrecedentAuthority counselSupplied = new VerifiedPrecedentAuthority(
                "counsel:abc123",
                "Arbitration Co. v. Builder Ltd. (2025 SCC OnLine Del 1234)",
                List.of(),
                "Interim stay warranting parity",
                "COUNSEL_SUPPLIED"
        );
        VerifiedPrecedentAuthority p2Auto = new VerifiedPrecedentAuthority(
                "sc_random_p2",
                "Random Unpinned Precedent v. State ((2021) 9 SCC 400)",
                List.of("General observation"),
                "Auto fallback candidate",
                "OPTIONAL_CORPUS"
        );

        // A. With 0 counsel-selected authorities, HybridTemplateDraftService strips P2 even if returned by provider
        when(precedentAuthorityProvider.resolveDraftingPrecedents(
                eq(workspace), eq(com.app.refirm.triage.domain.LegalDomain.CRIMINAL), anyList(), anyString(), any()))
                .thenReturn(new DraftingPrecedentResolution(
                        List.of(p2Auto),
                        List.of()
                ));
        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        ChatClient.ChatClientRequestSpec req = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(reasoningClient.prompt()).thenReturn(req);
        when(req.system(anyString())).thenReturn(req);
        when(req.user(userPromptCaptor.capture())).thenReturn(req);
        when(req.call()).thenReturn(call);
        when(call.content()).thenReturn(
                "<<<BLOCK:apprehension_of_arrest_and_fir_facts>>>\n1. Facts.\n<<<END_BLOCK>>>\n"
                        + "<<<BLOCK:grounds_for_anticipatory_bail>>>\n1. Ground on record facts.\n<<<END_BLOCK>>>\n"
                        + "<<<BLOCK:interim_protection_prayer>>>\nPrayers.\n<<<END_BLOCK>>>");

        HybridTemplateDraftService twoStateDraftService = new HybridTemplateDraftService(
                workspaceRepository,
                draftRepository,
                documentRepository,
                registryService,
                new TemplateFactResolver(),
                new TemplateRenderer(),
                conversationClient,
                new DocumentIntegrityPromptFormatter(),
                reasoningClient,
                true,
                null,
                precedentIndexRepository,
                savedAuthorityRepository,
                null,
                null,
                pageSearchService,
                legalRetrievalService,
                new AuthorityFirewallSanitizer(),
                new DomainStatuteFilter(),
                null,
                new TemplateToBlockParser(),
                new DocumentBlockRenderer(),
                null,
                false,
                precedentAuthorityProvider
        );
        twoStateDraftService.setIncludeOptionalAutoPrecedents(false);

        when(legalRetrievalService.retrieveUniversal3BucketStatutes(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new RetrievalResult("", List.of(), List.of(), List.of(), List.of(), List.of()));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        WorkspaceDraft draft0 = twoStateDraftService.initializeDraft(workspaceId, clerkUserId, "bnss_sec482_anticipatory_bail", Map.of());
        draft0.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft0));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft0));

        twoStateDraftService.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, "Draft bail");
        String zeroPinPrompt = userPromptCaptor.getValue();
        assertFalse(zeroPinPrompt.contains("Random Unpinned Precedent"),
                "Zero counsel-pinned workspace must NEVER send unapproved Priority 2 auto precedents to Terra");

        // B. DraftHealthService gives non-BLOCKED on 0-citation drafts
        DraftHealthReportDTO healthZeroCites = draftHealthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertNotEquals("BLOCKED", healthZeroCites.overallStatus());
        assertEquals(0, healthZeroCites.checks().stream()
                .filter(c -> "CITATION_GOOD_LAW".equals(c.code())).count());

        // C. With pinned + counsel-supplied + P2, production flag strips ONLY P2 while preserving P0 + COUNSEL_SUPPLIED
        when(precedentAuthorityProvider.resolveDraftingPrecedents(
                eq(workspace), eq(com.app.refirm.triage.domain.LegalDomain.CRIMINAL), anyList(), anyString(), any()))
                .thenReturn(new DraftingPrecedentResolution(
                        List.of(p0Pinned, counselSupplied, p2Auto),
                        List.of()
                ));
        twoStateDraftService.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, "Draft bail with pinned cases");
        String pinnedPrompt = userPromptCaptor.getValue();
        assertTrue(pinnedPrompt.contains("Sushila Aggarwal"), "Pinned SC_VERIFIED must be included");
        assertTrue(pinnedPrompt.contains("Arbitration Co."), "COUNSEL_SUPPLIED must be included");
        assertFalse(pinnedPrompt.contains("Random Unpinned Precedent"), "Production mode must exclude unapproved Priority 2 auto precedents");

        // D. AuthorityFirewallSanitizer accepts COUNSEL_SUPPLIED SCC OnLine / LiveLaw citations with 0 false warnings
        AuthorityFirewallSanitizer firewall = new AuthorityFirewallSanitizer();
        FirewallAuditResult fwRes = firewall.auditAndSanitizeMarkdown(
                "Applying Arbitration Co. v. Builder Ltd., 2025 SCC OnLine Del 1234, interim stay is warranted.",
                List.of(),
                List.of(counselSupplied),
                List.of()
        );
        assertEquals(0, fwRes.unverifiedCitationsStripped());
        assertTrue(fwRes.unverifiedAuthoritiesFlagged().isEmpty(),
                "COUNSEL_SUPPLIED SCC OnLine citation must trigger zero unverified warnings");
        assertFalse(fwRes.cleanedText().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));
    }

    @Test
    @DisplayName("4. Surgical Preview: SELECTED & AI_PICK strictly non-persistent, validates counts, emits crossReferenceWarning when paragraph count changes")
    void surgicalPreviewReadOnlyAndDetectsCrossRefWarning() throws Exception {
        String origGrounds = "1. Because the Applicant has deep roots in {{FACT:applicant_residence}}.\n2. Because custodial interrogation is unnecessary.";
        String prayerWithRef = "WHEREFORE it is prayed that this Hon'ble Court allow this petition on the grounds stated in paragraphs 1 and 2 above.";
        WorkspaceDraft draft = buildDraftWithBlocks(origGrounds, prayerWithRef, List.of("sc_sushila"), "Preserve this strategyPlan");

        when(draftRepository.findByDraftIdAndClerkUserId(draftId, clerkUserId)).thenReturn(Optional.of(draft));

        PrecedentIndexRecord sushila = buildScRecord(
                "sc_sushila",
                "Sushila Aggarwal v. State (NCT of Delhi)",
                "[2020] 2 S.C.R. 1",
                List.of("2020 INSC 106"),
                "CLAIMANT_PETITIONER",
                "Anticipatory bail protection extends across trial unless special grounds exist."
        );
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(sushila));
        when(precedentIndexRepository.findOkfExcerptsByAuthorityIds(List.of("sc_sushila")))
                .thenReturn(Map.of("sc_sushila", "Constitution Bench held s.438 CrPC protects personal liberty."));

        // Reject > 3 selected authorities (400)
        WeavePrecedentsPreviewRequest tooManyReq = new WeavePrecedentsPreviewRequest(
                WeaveMode.SELECTED, List.of("a", "b", "c", "d"), List.of(), "GROUNDS", null);
        ResponseStatusException ex4 = assertThrows(ResponseStatusException.class,
                () -> surgicalWeaveService.previewWeave(draftId, clerkUserId, workspaceId, tooManyReq));
        assertEquals(400, ex4.getStatusCode().value());

        // Reject 0 selected authorities (400)
        WeavePrecedentsPreviewRequest emptyReq = new WeavePrecedentsPreviewRequest(
                WeaveMode.SELECTED, List.of(), List.of(), "GROUNDS", null);
        ResponseStatusException ex0 = assertThrows(ResponseStatusException.class,
                () -> surgicalWeaveService.previewWeave(draftId, clerkUserId, workspaceId, emptyReq));
        assertEquals(400, ex0.getStatusCode().value());

        // Valid SELECTED preview weaving Sushila + COUNSEL_SUPPLIED + cleaning LaTeX $482(1)$ while changing para count 2 -> 3
        ArgumentCaptor<String> weaveUserPromptCaptor = ArgumentCaptor.forClass(String.class);
        ChatClient.ChatClientRequestSpec weaveReq = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient.CallResponseSpec weaveCall = mock(ChatClient.CallResponseSpec.class);
        when(reasoningClient.prompt()).thenReturn(weaveReq);
        when(weaveReq.system(anyString())).thenReturn(weaveReq);
        when(weaveReq.user(weaveUserPromptCaptor.capture())).thenReturn(weaveReq);
        when(weaveReq.call()).thenReturn(weaveCall);
        when(weaveCall.content()).thenReturn(
                "```markdown\n"
                        + "1. Because the Applicant has deep roots in {{FACT:applicant_residence}}.\n"
                        + "2. Because under Section $482(1)$ BNSS as held in Sushila Aggarwal v. State (NCT of Delhi), "
                        + "[2020] 2 S.C.R. 1, custodial interrogation is unnecessary.\n"
                        + "3. Because further parity follows Harpreet Singh v. State of Punjab, 2025 LiveLaw (PH) 118.\n"
                        + "```"
        );

        WeavePrecedentsPreviewRequest validReq = new WeavePrecedentsPreviewRequest(
                WeaveMode.SELECTED,
                List.of("sc_sushila"),
                List.of(new CounselCitationInput("Harpreet Singh v. State of Punjab", "2025 LiveLaw (PH) 118", "Parity applies")),
                "GROUNDS",
                "Weave into ground 2"
        );
        WeavePrecedentsPreviewResponse preview = surgicalWeaveService.previewWeave(draftId, clerkUserId, workspaceId, validReq);

        assertTrue(weaveUserPromptCaptor.getValue().contains("Client Party Perspective: CLAIMANT_PETITIONER"));
        assertTrue(weaveUserPromptCaptor.getValue().contains("READ-ONLY FACTS BLOCK"));
        assertTrue(weaveUserPromptCaptor.getValue().contains("READ-ONLY PRAYER BLOCK"));

        assertEquals("GROUNDS", preview.targetBlockKey());
        assertEquals(sha256(origGrounds), preview.baseBlockHash());
        assertTrue(preview.proposedContent().contains("{{FACT:applicant_residence}}"));
        assertTrue(preview.proposedContent().contains("Section 482(1) BNSS"), "LaTeX $482(1)$ must be stripped cleanly");
        assertFalse(preview.proposedContent().contains("$482(1)$"));
        assertEquals(2, preview.wovenAuthorities().size());
        assertTrue(preview.firewallWarnings().isEmpty());
        assertNotNull(preview.crossReferenceWarning(), "Paragraph count 2 -> 3 with PRAYER 'paragraphs 1 and 2' must trigger crossReferenceWarning");
        verify(draftRepository, never()).save(any());
        verify(savedAuthorityRepository, never()).save(any());

        // AI_PICK mode: uses zero-LLM shortlist, returns clean preview via MockMvc
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(legalRetrievalService.retrieveUniversal3BucketStatutes(anyString(), any(), anyString(), anyInt()))
                .thenReturn(new RetrievalResult("BNSS 482", List.of(), List.of("BNSS"), List.of(), List.of(), List.of()));
        when(precedentIndexRepository.searchPrecedents(any(PrecedentSearchCriteria.class)))
                .thenReturn(List.of(sushila));

        mockMvc.perform(post("/api/drafts/" + draftId + "/weave-precedents/preview")
                        .header("X-Clerk-User-Id", clerkUserId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"AI_PICK\",\"targetBlockKey\":\"GROUNDS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetBlockKey").value("GROUNDS"))
                .andExpect(jsonPath("$.wovenAuthorities[0].id").value("sc_sushila"));
        verify(draftRepository, never()).save(any());
    }

    @Test
    @DisplayName("5. Surgical Apply: enforces 409 hash conflict, updates ONLY target block, preserves strategyPlan & FACTS/PRAYER, clears readyToWeaveAuthorityIds")
    void surgicalApplyEnforcesOptimisticHashAndPreservesStrategyPlan() throws Exception {
        String origGrounds = "1. Because the Applicant is innocent.\n2. Because bail is the rule.";
        String origPrayer = "WHEREFORE grant anticipatory bail.";
        String counselId = PrecedentWorkspaceSearchAndRecommendService.buildCounselAuthorityId(
                "Harpreet Singh v. State of Punjab", "2025 LiveLaw (PH) 118");

        WorkspaceDraft draft = buildDraftWithBlocks(
                origGrounds, origPrayer, List.of("sc_sushila", counselId),
                "DO NOT WIPE STRATEGY PLAN"
        );
        when(draftRepository.findByDraftIdAndClerkUserIdForUpdate(draftId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(savedAuthorityRepository.existsByWorkspaceIdAndAuthorityIdAndClerkUserId(eq(workspaceId), anyString(), eq(clerkUserId)))
                .thenReturn(false);

        PrecedentIndexRecord sushila = buildScRecord(
                "sc_sushila", "Sushila Aggarwal v. State (NCT of Delhi)", "[2020] 2 S.C.R. 1",
                List.of("2020 INSC 106"), "CLAIMANT_PETITIONER", "Protection across trial.");
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(sushila));

        // A. Stale hash -> 409 Conflict
        WeavePrecedentsApplyRequest staleReq = new WeavePrecedentsApplyRequest(
                "GROUNDS", "deadbeef-stale-hash", "1. Updated.", List.of("sc_sushila"), List.of());
        ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
                () -> surgicalWeaveService.applyWeave(draftId, clerkUserId, workspaceId, staleReq));
        assertEquals(409, conflict.getStatusCode().value());
        verify(draftRepository, never()).save(any());

        // B. Matching hash -> updates GROUNDS only, clears applied IDs from readyToWeaveAuthorityIds, preserves strategyPlan
        String approvedText = "1. Because the Applicant is innocent under Sushila Aggarwal v. State (NCT of Delhi), [2020] 2 S.C.R. 1.\n"
                + "2. Because bail is the rule under Harpreet Singh v. State of Punjab, 2025 LiveLaw (PH) 118.";
        WeavePrecedentsApplyRequest applyReq = new WeavePrecedentsApplyRequest(
                "GROUNDS",
                sha256(origGrounds),
                approvedText,
                List.of("sc_sushila", counselId),
                List.of(new CounselCitationInput("Harpreet Singh v. State of Punjab", "2025 LiveLaw (PH) 118", "Bail is rule"))
        );

        WeavePrecedentsApplyResponse res = surgicalWeaveService.applyWeave(draftId, clerkUserId, workspaceId, applyReq);
        assertEquals(2, res.version());
        assertEquals("GROUNDS", res.updatedBlock().aiBlockKey());
        assertEquals(approvedText, res.updatedBlock().rawContent());
        assertEquals("DO NOT WIPE STRATEGY PLAN", res.verificationReport().strategyPlan());
        assertTrue(res.verificationReport().citedAuthorityIds().containsAll(List.of("sc_sushila", counselId)));
        assertTrue(res.verificationReport().readyToWeaveAuthorityIds().isEmpty());
        assertNotNull(res.healthReport());
        assertEquals("READY", res.healthReport().overallStatus());

        // FACTS & PRAYER remained 100% untouched
        assertEquals("1. Petitioner was falsely implicated.", draft.getDocumentBlocks().get(0).rawContent());
        assertEquals(origPrayer, draft.getDocumentBlocks().get(2).rawContent());
        verify(savedAuthorityRepository).insertIfAbsent(any(UUID.class), eq(workspaceId), eq(clerkUserId),
                eq(counselId), anyString(), anyString(), any());
        verify(workspaceRepository).findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId);
    }

    // ---------------------------------------------------------------- Audit hardening (P0 / P1)

    @Test
    @DisplayName("6. P0 #1: controller trusts only the authenticated principal (401 unauthenticated, 403 on mismatched header)")
    void controllerRejectsUnauthenticatedAndSpoofedHeader() throws Exception {
        SecurityContextHolder.clearContext();
        mockMvc.perform(get("/api/workspaces/" + workspaceId + "/precedents/recommended")
                        .header("X-Clerk-User-Id", clerkUserId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/drafts/" + draftId + "/weave-precedents/apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetBlockKey\":\"GROUNDS\",\"expectedBaseBlockHash\":\"x\",\"approvedContent\":\"y\"}"))
                .andExpect(status().isUnauthorized());

        authenticateAs(clerkUserId);
        mockMvc.perform(get("/api/workspaces/" + workspaceId + "/precedents/recommended")
                        .header("X-Clerk-User-Id", "victim_user"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/drafts/" + draftId + "/weave-precedents/preview")
                        .header("X-Clerk-User-Id", "victim_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"AI_PICK\",\"targetBlockKey\":\"GROUNDS\"}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(draftRepository, conversationClient, reasoningClient);
    }

    @Test
    @DisplayName("7. P0 #2: pinning an unresolvable non-counsel authorityId returns 404 and persists nothing")
    void pinRejectsUnresolvedScAuthority() {
        when(precedentIndexRepository.findByAuthorityId("sc_fake_999")).thenReturn(Optional.empty());
        PinPrecedentRequest fake = new PinPrecedentRequest(
                "sc_fake_999", "Fabricated v. Union of India", "2099 INSC 1", "Invented ratio", null);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> searchAndRecommendService.pinPrecedent(workspaceId, clerkUserId, fake));
        assertEquals(404, ex.getStatusCode().value());
        verify(savedAuthorityRepository, never()).insertIfAbsent(any(), any(), any(), any(), any(), any(), any());
        verify(savedAuthorityRepository, never()).save(any());
        assertTrue(workspace.getLatestDraftingContext().counselAuthorityRatios().isEmpty());
    }

    @Test
    @DisplayName("8. P1 #1: client-supplied counsel ids are recomputed on pin and malformed ones rejected (400) on unpin")
    void counselIdsAreServerDerivedAndValidated() {
        String title = "Harpreet Singh v. State of Punjab";
        String citation = "2025 LiveLaw (PH) 118";
        String spoofed = "counsel:" + "x".repeat(300);
        PinPrecedentRequest req = new PinPrecedentRequest(spoofed, title, citation, "Parity applies", null);

        PinPrecedentResponse res = searchAndRecommendService.pinPrecedent(workspaceId, clerkUserId, req);
        String expectedId = PrecedentWorkspaceSearchAndRecommendService.buildCounselAuthorityId(title, citation);
        assertEquals(expectedId, res.authorityId());
        assertNotEquals(spoofed, res.authorityId());
        assertTrue(res.authorityId().matches("^counsel:[0-9a-f]{16}$"));
        verify(savedAuthorityRepository).insertIfAbsent(any(UUID.class), eq(workspaceId), eq(clerkUserId),
                eq(expectedId), eq(title), eq(citation), any());

        for (String bad : List.of(spoofed, "counsel:NOT-HEX-0000000", "counsel:abc")) {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> searchAndRecommendService.unpinPrecedent(workspaceId, clerkUserId, bad, null));
            assertEquals(400, ex.getStatusCode().value());
        }
        verify(savedAuthorityRepository, never()).delete(any());
    }

    @Test
    @DisplayName("9. P1 #2: apply drops spoofed wovenAuthorityIds and keeps only verified ones")
    void applyStripsSpoofedWovenAuthorityIds() throws Exception {
        String origGrounds = "1. Because bail is the rule.";
        WorkspaceDraft draft = buildDraftWithBlocks(origGrounds, "WHEREFORE grant bail.", List.of(), "Plan");
        when(draftRepository.findByDraftIdAndClerkUserIdForUpdate(draftId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        PrecedentIndexRecord sushila = buildScRecord(
                "sc_sushila", "Sushila Aggarwal v. State (NCT of Delhi)", "[2020] 2 S.C.R. 1",
                List.of("2020 INSC 106"), "CLAIMANT_PETITIONER", "Protection across trial.");
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(sushila));

        WeavePrecedentsApplyRequest req = new WeavePrecedentsApplyRequest(
                "GROUNDS",
                sha256(origGrounds),
                "1. Because bail is the rule under Sushila Aggarwal v. State (NCT of Delhi), [2020] 2 S.C.R. 1.",
                List.of("sc_sushila", "sc_spoofed_unknown", "counsel:deadbeefdeadbeef"),
                List.of()
        );
        WeavePrecedentsApplyResponse res = surgicalWeaveService.applyWeave(draftId, clerkUserId, workspaceId, req);

        assertEquals(List.of("sc_sushila"), res.verificationReport().citedAuthorityIds());
        assertEquals(List.of("sc_sushila"), res.updatedBlock().citationsUsed());
        verify(workspaceRepository, never()).findByWorkspaceIdAndClerkUserIdForUpdate(any(), any());
    }

    @Test
    @DisplayName("10. P1 #3: preview and apply reject CAUSE_TITLE / AFFIDAVIT targets with 400")
    void weaveRejectsFormalBlockTargets() {
        List<DocumentBlock> blocks = List.of(
                new DocumentBlock("cause_title", BlockType.CAUSE_TITLE, BlockRole.HEADER, null, "CAUSE TITLE",
                        BlockAlign.CENTER, false, BlockStatus.STATIC, "IN THE HIGH COURT", "IN THE HIGH COURT",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("grounds", BlockType.AI_SECTION, BlockRole.AI_BODY, "GROUNDS", "GROUNDS",
                        BlockAlign.JUSTIFY, false, BlockStatus.READY, "1. Ground.", "1. Ground.",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("affidavit", BlockType.AFFIDAVIT, BlockRole.CLOSING, null, "AFFIDAVIT",
                        BlockAlign.LEFT, false, BlockStatus.STATIC, "I, the deponent...", "I, the deponent...",
                        List.of(), List.of(), Map.of())
        );
        WorkspaceDraft draft = buildDraftWithBlocks("1. Ground.", "WHEREFORE.", List.of(), null);
        draft.setDocumentBlocks(blocks);
        when(draftRepository.findByDraftIdAndClerkUserId(draftId, clerkUserId)).thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndClerkUserIdForUpdate(draftId, clerkUserId)).thenReturn(Optional.of(draft));

        WeavePrecedentsPreviewRequest previewReq = new WeavePrecedentsPreviewRequest(
                WeaveMode.SELECTED, List.of("sc_sushila"), List.of(), "cause_title", null);
        ResponseStatusException previewEx = assertThrows(ResponseStatusException.class,
                () -> surgicalWeaveService.previewWeave(draftId, clerkUserId, workspaceId, previewReq));
        assertEquals(400, previewEx.getStatusCode().value());

        WeavePrecedentsApplyRequest applyReq = new WeavePrecedentsApplyRequest(
                "affidavit", "any-hash", "Rewritten affidavit", List.of(), List.of());
        ResponseStatusException applyEx = assertThrows(ResponseStatusException.class,
                () -> surgicalWeaveService.applyWeave(draftId, clerkUserId, workspaceId, applyReq));
        assertEquals(400, applyEx.getStatusCode().value());

        verify(draftRepository, never()).save(any());
        verifyNoInteractions(conversationClient, reasoningClient);
    }

    @Test
    @DisplayName("11. P1 #6: LIKE metacharacters in search input are escaped")
    void likeWildcardsAreEscaped() {
        assertEquals("\\%\\%", PrecedentIndexRepository.escapeLikePattern("%%"));
        assertEquals("a\\_b\\\\c", PrecedentIndexRepository.escapeLikePattern("a_b\\c"));
        assertEquals("sushila", PrecedentIndexRepository.escapeLikePattern("sushila"));
        assertEquals("", PrecedentIndexRepository.escapeLikePattern(null));
    }

    @Test
    @DisplayName("12. P1 #7: '(2024) SCC OnLine SC 5' and '[2024] INSC 5' extract, normalise and verify cleanly")
    void bracketedNeutralAndOnlineCitationsVerifyCleanly() {
        assertTrue(AuthorityFirewallSanitizer.extractNormalizedCitationTokens("relied on (2024) SCC OnLine SC 5 here")
                .contains("(2024)scconlinesc5"));
        assertTrue(AuthorityFirewallSanitizer.extractNormalizedCitationTokens("relied on [2024] INSC 5 here")
                .contains("[2024]insc5"));
        assertEquals(
                AuthorityFirewallSanitizer.normalizeCaseTitle("Alpha Traders v. Union of India"),
                AuthorityFirewallSanitizer.normalizeCaseTitle("Alpha Traders v. Union of India (2024) SCC OnLine SC 5"));
        assertEquals(
                AuthorityFirewallSanitizer.normalizeCaseTitle("Beta Mills v. State of Gujarat"),
                AuthorityFirewallSanitizer.normalizeCaseTitle("Beta Mills v. State of Gujarat [2024] INSC 5"));

        List<VerifiedPrecedentAuthority> allowed = List.of(
                new VerifiedPrecedentAuthority("sc_alpha", "Alpha Traders v. Union of India ((2024) SCC OnLine SC 5)",
                        List.of(), "Ratio", "VERIFIED_CORPUS"),
                new VerifiedPrecedentAuthority("sc_beta", "Beta Mills v. State of Gujarat ([2024] INSC 5)",
                        List.of(), "Ratio", "VERIFIED_CORPUS")
        );
        FirewallAuditResult res = new AuthorityFirewallSanitizer().auditAndSanitizeMarkdown(
                "1. As held in Alpha Traders v. Union of India, (2024) SCC OnLine SC 5, the levy fails.\n"
                        + "2. See also Beta Mills v. State of Gujarat, [2024] INSC 5.",
                List.of(), allowed, List.of());
        assertEquals(0, res.unverifiedCitationsStripped());
        assertTrue(res.unverifiedAuthoritiesFlagged().isEmpty());
        assertTrue(res.cleanedText().contains("(2024) SCC OnLine SC 5"));
        assertTrue(res.cleanedText().contains("[2024] INSC 5"));
    }

    @Test
    @DisplayName("12. Pinned list: hydrates SC_VERIFIED from the index and COUNSEL_SUPPLIED from the ratio map, with draft flags, zero LLM")
    void pinnedListHydratesVerifiedAndCounselWithDraftFlags() throws Exception {
        String counselId = PrecedentWorkspaceSearchAndRecommendService.buildCounselAuthorityId(
                "Harpreet Singh v. State of Punjab", "2025 LiveLaw (PH) 118");
        workspace.setLatestDraftingContext(new DraftingContext(
                "Bail u/s 482 BNSS", null, List.of(new StatutePin("BNSS", "482", "Anticipatory Bail")), null,
                List.of(), null, null, null, Map.of(counselId, "Custodial interrogation unnecessary where recovery is complete.")));

        PrecedentIndexRecord sibbia = buildScRecord("sc_sibbia", "Gurbaksh Singh Sibbia v. State of Punjab",
                "(1980) 2 SCC 565", List.of("1980 INSC 68"), "CLAIMANT_PETITIONER", "Discretion must not be fettered.");
        when(precedentIndexRepository.findByAuthorityIds(List.of("sc_sibbia", "sc_gone")))
                .thenReturn(List.of(sibbia));
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(
                        new WorkspaceSavedAuthority(workspaceId, clerkUserId, counselId,
                                "Harpreet Singh v. State of Punjab", "2025 LiveLaw (PH) 118"),
                        new WorkspaceSavedAuthority(workspaceId, clerkUserId, "sc_sibbia", "stale title", "stale"),
                        new WorkspaceSavedAuthority(workspaceId, clerkUserId, "sc_gone", "Removed v. Index", "2001 X 1")));

        WorkspaceDraft draft = buildDraftWithBlocks("1. Grounds text.", "PRAYER: Grant bail.", List.of(counselId), "plan");
        draft.setVerificationReport(new DraftVerificationReport(
                0, List.of(), 0, List.of(), List.of("sc_sibbia"), List.of(), Instant.now(),
                List.of(), List.of(), "plan", List.of(counselId)));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        List<PinnedPrecedentDTO> pinned = searchAndRecommendService.listPinned(workspaceId, draftId, clerkUserId);
        assertEquals(3, pinned.size());

        PinnedPrecedentDTO counsel = pinned.get(0);
        assertEquals(counselId, counsel.id());
        assertEquals("COUNSEL_SUPPLIED", counsel.sourceType());
        assertEquals("2025 LiveLaw (PH) 118", counsel.reportedCitation());
        assertNull(counsel.neutralCitation());
        assertEquals("Custodial interrogation unnecessary where recovery is complete.", counsel.oneLineRatio());
        assertTrue(counsel.readyToWeave());
        assertFalse(counsel.alreadyCitedInDraft());

        PinnedPrecedentDTO sc = pinned.get(1);
        assertEquals("SC_VERIFIED", sc.sourceType());
        assertEquals("Gurbaksh Singh Sibbia v. State of Punjab", sc.caseTitle());
        assertEquals("1980 INSC 68", sc.neutralCitation());
        assertEquals("(1980) 2 SCC 565", sc.reportedCitation());
        assertTrue(sc.alreadyCitedInDraft());
        assertFalse(sc.readyToWeave());

        assertEquals("SAVED_UNRESOLVED", pinned.get(2).sourceType());

        // Same contract through the controller alias; no draftId means no draft lookup and false flags.
        mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/precedents/pinned"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].sourceType").value("COUNSEL_SUPPLIED"))
                .andExpect(jsonPath("$[0].readyToWeave").value(false))
                .andExpect(jsonPath("$[1].alreadyCitedInDraft").value(false));
        verifyNoInteractions(conversationClient, reasoningClient);
        verify(savedAuthorityRepository, never()).save(any());
    }

    @Test
    @DisplayName("13. Pinned list: 401 unauthenticated, 403 spoofed header, 404 for a draft outside the workspace or a foreign workspace")
    void pinnedListEnforcesOwnershipAndDraftScope() throws Exception {
        UUID foreignDraft = UUID.randomUUID();
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(foreignDraft, workspaceId, clerkUserId))
                .thenReturn(Optional.empty());
        UUID foreignWorkspace = UUID.randomUUID();
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(foreignWorkspace, clerkUserId))
                .thenReturn(Optional.empty());

        mockMvc.perform(get("/api/workspaces/" + workspaceId + "/precedents/pinned")
                        .param("draftId", foreignDraft.toString()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/workspaces/" + foreignWorkspace + "/precedents/pinned"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/workspaces/" + workspaceId + "/precedents/pinned")
                        .header("X-Clerk-User-Id", "victim_user"))
                .andExpect(status().isForbidden());

        SecurityContextHolder.clearContext();
        mockMvc.perform(get("/api/workspaces/" + workspaceId + "/precedents/pinned"))
                .andExpect(status().isUnauthorized());

        verify(savedAuthorityRepository, never()).findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(any(), any());
    }

    private static void authenticateAs(String userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private static String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
