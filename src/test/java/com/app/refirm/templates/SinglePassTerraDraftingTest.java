package com.app.refirm.templates;

import com.app.refirm.arguments.domain.DraftingFilingPosture;
import com.app.refirm.arguments.domain.DraftingPrecedentResolution;
import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.PrecedentAuthorityProvider;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.DraftHealthService;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("Single-Pass Terra Drafting Engine Tests")
class SinglePassTerraDraftingTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceDocumentRepository documentRepository;
    private PrecedentAuthorityProvider precedentAuthorityProvider;
    private LegalRetrievalService legalRetrievalService;
    private WorkspacePageSearchService pageSearchService;
    private TemplateRegistryService registryService;
    private ChatClient conversationClient;
    private ChatClient reasoningClient;

    private UUID workspaceId;
    private UUID draftId;
    private String clerkUserId = "adv_single_pass";
    private LegalWorkspace workspace;

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        precedentAuthorityProvider = mock(PrecedentAuthorityProvider.class);
        legalRetrievalService = mock(LegalRetrievalService.class);
        pageSearchService = mock(WorkspacePageSearchService.class);
        conversationClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        reasoningClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();

        workspaceId = UUID.randomUUID();
        draftId = UUID.randomUUID();

        workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(LegalDomain.CRIMINAL);
        workspace.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);

        PartyEntity state = new PartyEntity("State", EntityRole.GOVERNMENT_BODY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE);
        PartyEntity client = new PartyEntity("Arjun Rao", EntityRole.OPPOSITE_PARTY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE);
        com.app.refirm.triage.domain.ExtractedFacts ef = new com.app.refirm.triage.domain.ExtractedFacts(
                LegalDomain.CRIMINAL, state, null, List.of(client), List.of(), 0.0
        );
        workspace.setFactLedger(CaseFactLedger.initial(ef, null));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private HybridTemplateDraftService createService(boolean useReasoningModel) {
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
                null,
                null,
                null,
                null,
                pageSearchService,
                legalRetrievalService,
                new AuthorityFirewallSanitizer(),
                new DomainStatuteFilter(),
                new ArgumentSheetPublicSanitizer(),
                new TemplateToBlockParser(),
                new DocumentBlockRenderer(),
                null,
                false,
                precedentAuthorityProvider
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void postFilterStatutesAndSinglePassBlock1Block2CacheOrder() {
        // Polluted statutePack with only foreign Consumer Act -> DomainStatuteFilter empties it -> retrieval runs!
        workspace.setLatestDraftingContext(new DraftingContext(
                "FIR narrative",
                (com.app.refirm.triage.domain.ExtractedFacts) null,
                List.of(new StatutePin("Consumer Protection Act, 2019", "Section 35", "Foreign act")),
                null,
                null
        ));
        when(legalRetrievalService.retrieveUniversal3BucketStatutes(anyString(), eq(LegalDomain.CRIMINAL), anyString(), anyInt()))
                .thenReturn(new LegalRetrievalService.RetrievalResult(
                        "", List.of(), List.of(), List.of(),
                        List.of(new LegalRetrievalService.StatuteFile("Bharatiya Nagarik Suraksha Sanhita, 2023", "BNSS_483.txt", "Sec 483 Bail", "483")),
                        List.of()
                ));

        when(precedentAuthorityProvider.resolveDraftingPrecedents(
                eq(workspace), eq(LegalDomain.CRIMINAL), anyList(), anyString(), eq(DraftingFilingPosture.MOVING)
        )).thenReturn(new DraftingPrecedentResolution(List.of(
                new VerifiedPrecedentAuthority("auth_p0", "Pinned Caution Case (2019) 1 SCC 1", List.of(), "Ratio P0", "SAVED_AUTHORITY", "POTENTIALLY_OVERRULED", 0),
                new VerifiedPrecedentAuthority("auth_p2", "Sanjay Chandra v. CBI (2012) 1 SCC 40", List.of(), "Ratio P2", "VERIFIED_CORPUS", "GOOD_LAW", 2)
        ), List.of("Excluded OVERRULED pinned authority: Old Overruled Case")));

        HybridTemplateDraftService service = createService(true);
        // This test asserts the optional auto-retrieved group, so it opts in explicitly (production default is false).
        service.setIncludeOptionalAutoPrecedents(true);
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        ArgumentCaptor<String> sysCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> userCaptor = ArgumentCaptor.forClass(String.class);
        ChatClient.ChatClientRequestSpec req = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(reasoningClient.prompt()).thenReturn(req);
        when(req.system(sysCaptor.capture())).thenReturn(req);
        when(req.user(userCaptor.capture())).thenReturn(req);
        when(req.call()).thenReturn(call);
        when(call.content()).thenReturn("""
                <<<BLOCK:procedural_history_and_prior_orders>>>
                1. Procedural facts grounded in FIR record.
                <<<END_BLOCK>>>
                <<<BLOCK:grounds_under_sec483_bnss>>>
                2. Relying on Sanjay Chandra v. CBI (2012) 1 SCC 40 under Section 483 BNSS.
                <<<END_BLOCK>>>
                <<<BLOCK:undertakings_and_prayer_sec483>>>
                3. Prayer seeking regular bail.
                <<<END_BLOCK>>>
                """);

        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, "Focus on custody duration");
        assertEquals(DraftPopulationStatus.COMPLETED, done.getPopulationStatus());
        verifyNoInteractions(conversationClient);

        ArgumentCaptor<List<String>> statuteCaptor = ArgumentCaptor.forClass(List.class);
        verify(precedentAuthorityProvider).resolveDraftingPrecedents(
                eq(workspace), eq(LegalDomain.CRIMINAL), statuteCaptor.capture(), anyString(), eq(DraftingFilingPosture.MOVING)
        );
        List<String> postFilterPassed = statuteCaptor.getValue();
        assertTrue(postFilterPassed.stream().noneMatch(s -> s.contains("Consumer Protection")),
                "Foreign statute must be filtered out BEFORE calling precedent provider");
        assertTrue(postFilterPassed.stream().anyMatch(s -> s.contains("483")),
                "Domain-relevant fallback statute must reach precedent provider");

        assertEquals(HybridTemplateDraftService.STATIC_DRAFTING_SYSTEM_PROMPT, sysCaptor.getValue());
        String userPrompt = userCaptor.getValue();
        int idxBlock1 = userPrompt.indexOf("=== BLOCK 1:");
        int idxBlock2 = userPrompt.indexOf("=== BLOCK 2:");
        assertTrue(idxBlock1 >= 0 && idxBlock2 > idxBlock1, "Prompt must order Block 1 prefix strictly before Block 2 suffix");
        assertTrue(userPrompt.contains("[Caution: POTENTIALLY_OVERRULED]"), "Block 1 must carry caution tag");
        assertTrue(userPrompt.contains("COMPLETE INSTRUMENT SHELL"), "Block 2 must include full template skeletonMarkdown");
        assertTrue(done.getVerificationReport().negativeTreatmentAlerts().stream()
                .anyMatch(a -> a.contains("POTENTIALLY_OVERRULED") && a.contains("Pinned Caution Case")));

        // M5: withheld pinned authorities reach the advocate-facing alerts
        assertTrue(done.getVerificationReport().negativeTreatmentAlerts()
                .contains("Excluded OVERRULED pinned authority: Old Overruled Case"));

        // M1: counsel-selected vs optional auto-retrieved groups, each authority in the right group
        int idxCounsel = userPrompt.indexOf("### COUNSEL-SELECTED AUTHORITIES");
        int idxOptional = userPrompt.indexOf("### OPTIONAL AUTO-RETRIEVED AUTHORITIES");
        assertTrue(idxCounsel >= 0 && idxOptional > idxCounsel, "Block 1 must split counsel-selected and optional authorities");
        int idxP0 = userPrompt.indexOf("Pinned Caution Case");
        int idxP2 = userPrompt.indexOf("Sanjay Chandra v. CBI");
        assertTrue(idxP0 > idxCounsel && idxP0 < idxOptional, "Priority 0 authority belongs to the counsel-selected group");
        assertTrue(idxP2 > idxOptional && idxP2 < idxBlock2, "Priority 2 authority belongs to the optional group");

        // L3: most-stable first — statutes and authorities before the fact ledger, particulars last in Block 1
        int idxStatutes = userPrompt.indexOf("### GOVERNING STATUTE PACK");
        int idxFacts = userPrompt.indexOf("### EXTRACTED FACT GRAPH");
        int idxParticulars = userPrompt.indexOf("### RESOLVED CASE PARTICULARS");
        assertTrue(idxStatutes > idxBlock1 && idxStatutes < idxCounsel);
        assertTrue(idxOptional < idxFacts && idxFacts < idxParticulars && idxParticulars < idxBlock2,
                "Block 1 order must be statutes -> authorities -> annexures -> facts -> particulars");
        assertTrue(done.getVerificationReport().incompleteSections().isEmpty());
    }

    @Test
    void lockedBlocksSkippedPreservedInBlock2AndAllLockedShortCircuits() {
        HybridTemplateDraftService service = createService(false);
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        String lockedContent = "MANUAL LOCKED CUSTODY TIMELINE";
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, "procedural_history_and_prior_orders", lockedContent, true);

        ArgumentCaptor<String> userCaptor = ArgumentCaptor.forClass(String.class);
        ChatClient.ChatClientRequestSpec req = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(conversationClient.prompt()).thenReturn(req);
        when(req.system(anyString())).thenReturn(req);
        when(req.user(userCaptor.capture())).thenReturn(req);
        when(req.call()).thenReturn(call);
        when(call.content()).thenReturn("""
                <<<BLOCK:grounds_under_sec483_bnss>>>
                2. Grounds paragraph.
                <<<END_BLOCK>>>
                <<<BLOCK:undertakings_and_prayer_sec483>>>
                3. Prayer paragraph.
                <<<END_BLOCK>>>
                """);

        WorkspaceDraft afterPartial = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);
        assertEquals(lockedContent, afterPartial.getGeneratedAiBlocks().get("procedural_history_and_prior_orders"));
        assertTrue(userCaptor.getValue().contains("<<<LOCKED:procedural_history_and_prior_orders>>>"),
                "Locked block content must be passed verbatim in Block 2");

        // Now lock the remaining 2 blocks -> zero LLM calls!
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, "grounds_under_sec483_bnss", "L2", true);
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, "undertakings_and_prayer_sec483", "L3", true);
        reset(conversationClient);

        WorkspaceDraft allLockedDone = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);
        assertEquals(DraftPopulationStatus.COMPLETED, allLockedDone.getPopulationStatus());
        verifyNoInteractions(conversationClient, reasoningClient);
    }

    @Test
    void caseATotalDelimiterFailureRetriesOnceThenCommitsFailedWithRetryableMessage() {
        HybridTemplateDraftService service = createService(true);
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        when(reasoningClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("Unstructured prose without any block delimiters.")
                .thenReturn("Still broken unstructured retry prose.");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null));
        assertEquals("Model did not return delimited sections; retryable", ex.getMessage());
        assertEquals(DraftPopulationStatus.FAILED, draft.getPopulationStatus());
        assertEquals("Model did not return delimited sections; retryable", draft.getPopulationError());
        verify(reasoningClient.prompt().system(anyString()).user(anyString()).call(), times(2)).content();
        verifyNoInteractions(conversationClient);
    }

    @Test
    void caseBPartialMissingFillsOnlyMissingBlockUsingSameClientAndStaticPrompt() {
        HybridTemplateDraftService service = createService(true);
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        ArgumentCaptor<String> sysCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> userCaptor = ArgumentCaptor.forClass(String.class);
        ChatClient.ChatClientRequestSpec req = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(reasoningClient.prompt()).thenReturn(req);
        when(req.system(sysCaptor.capture())).thenReturn(req);
        when(req.user(userCaptor.capture())).thenReturn(req);
        when(req.call()).thenReturn(call);

        // 1st call returns 2 of 3 blocks (omitting grounds_under_sec483_bnss); 2nd call recovers only missing key
        when(call.content())
                .thenReturn("""
                        <<<BLOCK:procedural_history_and_prior_orders>>>
                        1. Procedural facts.
                        <<<END_BLOCK>>>
                        <<<BLOCK:undertakings_and_prayer_sec483>>>
                        3. Bail undertaking and prayer.
                        <<<END_BLOCK>>>
                        """)
                .thenReturn("""
                        <<<BLOCK:grounds_under_sec483_bnss>>>
                        2. Recovered bail grounds paragraph.
                        <<<END_BLOCK>>>
                        """);

        WorkspaceDraft result = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

        assertEquals(DraftPopulationStatus.COMPLETED, result.getPopulationStatus());
        assertEquals(2, sysCaptor.getAllValues().size(), "Expected 1 single-pass call + 1 targeted missing-key call");
        assertEquals(HybridTemplateDraftService.STATIC_DRAFTING_SYSTEM_PROMPT, sysCaptor.getAllValues().get(0));
        assertEquals(HybridTemplateDraftService.STATIC_DRAFTING_SYSTEM_PROMPT, sysCaptor.getAllValues().get(1));

        String singlePassPrompt = userCaptor.getAllValues().get(0);
        String recoveryPrompt = userCaptor.getAllValues().get(1);
        String block1Prefix = singlePassPrompt.substring(0, singlePassPrompt.indexOf("=== BLOCK 2:"));
        assertTrue(recoveryPrompt.startsWith(block1Prefix),
                "Targeted missing-key recovery MUST reuse the exact identical Block 1 prefix for prompt cache parity");
        assertTrue(recoveryPrompt.contains("TARGET MISSING SECTION") && recoveryPrompt.contains("grounds_under_sec483_bnss"));
        assertTrue(result.getGeneratedAiBlocks().get("grounds_under_sec483_bnss").contains("Recovered bail grounds paragraph."));
        verifyNoInteractions(conversationClient);
    }

    @Test
    void firewallCitingOnlyUsedAuthorityIdsPerBlockProvenanceAndMidFlightManualEditGuard() {
        WorkspaceDocument doc1 = new WorkspaceDocument();
        doc1.setDocumentId(UUID.randomUUID());
        doc1.setWorkspaceId(workspaceId);
        doc1.setClerkUserId(clerkUserId);
        doc1.setFileName("FIR_Copy.pdf");
        doc1.setDocumentType(DocumentType.FIR_CHARGESHEET);
        doc1.setIngestionStatus(IngestionStatus.READY);

        WorkspaceDocument doc2 = new WorkspaceDocument();
        doc2.setDocumentId(UUID.randomUUID());
        doc2.setWorkspaceId(workspaceId);
        doc2.setClerkUserId(clerkUserId);
        doc2.setFileName("Medical_Report.pdf");
        doc2.setDocumentType(DocumentType.EVIDENCE_OTHER);
        doc2.setIngestionStatus(IngestionStatus.READY);

        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of(doc1, doc2));

        when(precedentAuthorityProvider.resolveDraftingPrecedents(
                eq(workspace), any(), anyList(), anyString(), any()
        )).thenReturn(new DraftingPrecedentResolution(List.of(
                new VerifiedPrecedentAuthority("auth_used", "Arnesh Kumar v. State of Bihar (2014) 8 SCC 273", List.of(), "7-year arrest check", "SAVED_AUTHORITY", "GOOD_LAW", 0),
                new VerifiedPrecedentAuthority("auth_unused", "Satender Kumar Antil v. CBI (2022) 10 SCC 51", List.of(), "Bail categories", "VERIFIED_CORPUS", "GOOD_LAW", 2)
        ), List.of()));

        HybridTemplateDraftService service = createService(true);
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);

        // Simulate Tx1 FOR UPDATE followed by Tx2 FOR UPDATE where advocate manually edited block 3 mid-flight!
        List<WorkspaceDraft> lockCalls = new ArrayList<>();
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenAnswer(inv -> {
                    if (!lockCalls.isEmpty()) {
                        // Second FOR UPDATE (Tx2): simulate advocate editing block 3 rawContent mid-flight!
                        List<DocumentBlock> updatedBlocks = new ArrayList<>();
                        for (DocumentBlock b : draft.getDocumentBlocks()) {
                            if ("undertakings_and_prayer_sec483".equals(b.aiBlockKey())) {
                                updatedBlocks.add(b.withManualEdit("ADVOCATE MID-FLIGHT EDIT", "ADVOCATE MID-FLIGHT EDIT", false));
                            } else {
                                updatedBlocks.add(b);
                            }
                        }
                        draft.setDocumentBlocks(updatedBlocks);
                        draft.getGeneratedAiBlocks().put("undertakings_and_prayer_sec483", "ADVOCATE MID-FLIGHT EDIT");
                    }
                    lockCalls.add(draft);
                    return Optional.of(draft);
                });

        when(reasoningClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("""
                        <<<BLOCK:procedural_history_and_prior_orders>>>
                        1. Pursuant to Annexure P-1, FIR was registered against Applicant.
                        <<<END_BLOCK>>>
                        <<<BLOCK:grounds_under_sec483_bnss>>>
                        2. Per Arnesh Kumar v. State of Bihar (2014) 8 SCC 273 and Medical_Report.pdf, custodial interrogation is unnecessary. Fake Corp v. State (2099) 99 SCC 999.
                        <<<END_BLOCK>>>
                        <<<BLOCK:undertakings_and_prayer_sec483>>>
                        3. LLM prayer text that MUST NOT overwrite mid-flight advocate edit.
                        <<<END_BLOCK>>>
                        """);

        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

        // 1. Only actually cited authority ("auth_used") appears in citedAuthorityIds; "auth_unused" is excluded!
        assertEquals(List.of("auth_used"), done.getVerificationReport().citedAuthorityIds());
        assertFalse(done.getVerificationReport().citedAuthorityIds().contains("auth_unused"));
        assertTrue(done.getVerificationReport().unverifiedCitationsStripped() >= 1);

        // 2. Per-block provenance matches cited documents
        DocumentBlock b1 = done.getDocumentBlocks().stream()
                .filter(b -> "procedural_history_and_prior_orders".equals(b.aiBlockKey())).findFirst().orElseThrow();
        assertTrue(b1.provenanceRefs().stream().anyMatch(r -> doc1.getDocumentId().equals(r.documentId())));
        assertFalse(b1.provenanceRefs().stream().anyMatch(r -> doc2.getDocumentId().equals(r.documentId())));

        DocumentBlock b2 = done.getDocumentBlocks().stream()
                .filter(b -> "grounds_under_sec483_bnss".equals(b.aiBlockKey())).findFirst().orElseThrow();
        assertTrue(b2.provenanceRefs().stream().anyMatch(r -> doc2.getDocumentId().equals(r.documentId())));
        assertFalse(b2.provenanceRefs().stream().anyMatch(r -> doc1.getDocumentId().equals(r.documentId())));

        // 3. Mid-flight manual edit on block 3 was preserved!
        assertEquals("ADVOCATE MID-FLIGHT EDIT", done.getGeneratedAiBlocks().get("undertakings_and_prayer_sec483"));
        // M3: the skipped section is reported instead of hiding behind COMPLETED
        assertTrue(done.getVerificationReport().incompleteSections().stream()
                .anyMatch(s -> s.contains("[undertakings_and_prayer_sec483]") && s.contains("edited during generation")));
    }

    @Test
    void draftHealthMissingParticularsRemediationCoversInlineFillMarkers() {
        HybridTemplateDraftService service = createService(false);
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        draft.setMissingParticularKeys(List.of("arrest_date"));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));

        DraftHealthService healthService = new DraftHealthService(
                workspaceRepository, draftRepository, null, null, null, registryService, null
        );
        DraftHealthReportDTO report = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);

        DraftHealthReportDTO.DraftHealthIssue missingIssue = report.checks().stream()
                .filter(c -> "MISSING_PARTICULARS".equals(c.code())).findFirst().orElseThrow();
        assertTrue(missingIssue.remediation().contains("Fields tab"));
        assertTrue(missingIssue.remediation().contains("[FILL: ...] placeholders in the draft"));
        assertFalse(missingIssue.remediation().contains("/particulars"));
    }
}
