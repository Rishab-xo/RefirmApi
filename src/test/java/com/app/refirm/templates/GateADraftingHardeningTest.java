package com.app.refirm.templates;

import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.DraftHealthService;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Gate A hardening: tolerant delimiter parsing (H2), run-ownership guard and executor rejection (H3),
 * recovery prompt discipline and incomplete-section reporting (M2-M4), refine mid-flight guard (M7),
 * and the 1 July 2024 / Order VI prompt wording (H1, H1b).
 */
@DisplayName("Gate A Drafting Hardening Tests")
class GateADraftingHardeningTest {

    private static final String K1 = "procedural_history_and_prior_orders";
    private static final String K2 = "grounds_under_sec483_bnss";
    private static final String K3 = "undertakings_and_prayer_sec483";

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceDocumentRepository documentRepository;
    private TemplateRegistryService registryService;
    private ChatClient conversationClient;
    private ChatClient reasoningClient;

    private UUID workspaceId;
    private UUID draftId;
    private final String clerkUserId = "adv_gate_a";

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        documentRepository = mock(WorkspaceDocumentRepository.class);
        conversationClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        reasoningClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();

        workspaceId = UUID.randomUUID();
        draftId = UUID.randomUUID();

        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(LegalDomain.CRIMINAL);
        workspace.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        PartyEntity state = new PartyEntity("State", EntityRole.GOVERNMENT_BODY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE);
        PartyEntity client = new PartyEntity("Arjun Rao", EntityRole.OPPOSITE_PARTY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE);
        workspace.setFactLedger(CaseFactLedger.initial(new com.app.refirm.triage.domain.ExtractedFacts(
                LegalDomain.CRIMINAL, state, null, List.of(client), List.of(), 0.0), null));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(draftRepository.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private HybridTemplateDraftService createService(ExecutorService executor) {
        return new HybridTemplateDraftService(
                workspaceRepository, draftRepository, documentRepository, registryService,
                new TemplateFactResolver(), new TemplateRenderer(), conversationClient,
                new DocumentIntegrityPromptFormatter(), reasoningClient, true,
                null, null, null, null, null, null, mock(LegalRetrievalService.class),
                new AuthorityFirewallSanitizer(), new DomainStatuteFilter(), new ArgumentSheetPublicSanitizer(),
                new TemplateToBlockParser(), new DocumentBlockRenderer(),
                executor, false, null
        );
    }

    private WorkspaceDraft newBailDraft(HybridTemplateDraftService service) {
        WorkspaceDraft draft = service.initializeDraft(workspaceId, clerkUserId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(draft));
        return draft;
    }

    /** Wires the reasoning client so every call's user prompt is captured and outputs are returned in order. */
    private ArgumentCaptor<String> stubReasoning(String first, String... rest) {
        ArgumentCaptor<String> userCaptor = ArgumentCaptor.forClass(String.class);
        ChatClient.ChatClientRequestSpec req = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(reasoningClient.prompt()).thenReturn(req);
        when(req.system(anyString())).thenReturn(req);
        when(req.user(userCaptor.capture())).thenReturn(req);
        when(req.call()).thenReturn(call);
        when(call.content()).thenReturn(first, rest);
        return userCaptor;
    }

    // ---------------------------------------------------------------- H2 parser

    @Test
    @DisplayName("H2: missing END_BLOCK never swallows the next section; stray markers stripped; first duplicate wins")
    void missingEndBlockDoesNotSwallowNextSection() {
        HybridTemplateDraftService service = createService(null);
        newBailDraft(service);
        ArgumentCaptor<String> prompts = stubReasoning("""
                <<<BLOCK:procedural_history_and_prior_orders>>>
                1. Procedural facts paragraph.
                <<<BLOCK:grounds_under_sec483_bnss>>>
                2. Grounds paragraph.<<<END_LOCKED>>>
                <<<END_BLOCK>>>
                <<<BLOCK:grounds_under_sec483_bnss>>>
                DUPLICATE grounds that must be ignored.
                <<<END_BLOCK>>>
                <<<BLOCK:undertakings_and_prayer_sec483>>>
                3. Prayer paragraph without a closing marker""");

        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

        assertEquals(DraftPopulationStatus.COMPLETED, done.getPopulationStatus());
        assertEquals(1, prompts.getAllValues().size(), "All three sections parsed: no retry and no recovery call");
        assertEquals("1. Procedural facts paragraph.", done.getGeneratedAiBlocks().get(K1));
        assertEquals("2. Grounds paragraph.", done.getGeneratedAiBlocks().get(K2));
        assertEquals("3. Prayer paragraph without a closing marker", done.getGeneratedAiBlocks().get(K3));
        assertFalse(done.getRenderedMarkdown().contains("<<<"), "No protocol marker may reach the rendered filing");
        assertFalse(done.getRenderedMarkdown().contains("DUPLICATE"));
        assertTrue(done.getVerificationReport().incompleteSections().isEmpty());
    }

    // ---------------------------------------------------------------- M2 / M3 / M4 recovery

    @Test
    @DisplayName("M4: recovery reuses Block 1 + full Block 2 (skeleton) + this run's drafted text, never stale prior text")
    void recoveryReusesFullBlock2AndOnlyThisRunsSiblings() {
        HybridTemplateDraftService service = createService(null);
        WorkspaceDraft draft = newBailDraft(service);
        // Prior run left unlocked text in every section: none of it may be shown as "already drafted".
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, K1, "STALE PRIOR RUN TEXT ONE", false);
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, K2, "STALE PRIOR RUN TEXT TWO", false);
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, K3, "STALE PRIOR RUN TEXT THREE", false);
        assertEquals(4, draft.getVersion());

        String longSibling = "1. " + "Procedural detail. ".repeat(40) + "END-OF-SIBLING";
        ArgumentCaptor<String> prompts = stubReasoning(
                "<<<BLOCK:" + K1 + ">>>\n" + longSibling + "\n<<<END_BLOCK>>>\n"
                        + "<<<BLOCK:" + K3 + ">>>\n3. Prayer.\n<<<END_BLOCK>>>",
                "<<<BLOCK:" + K2 + ">>>\n2. Recovered grounds.\n<<<END_BLOCK>>>");

        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

        assertEquals(2, prompts.getAllValues().size());
        String singlePass = prompts.getAllValues().get(0);
        String recovery = prompts.getAllValues().get(1);
        String sharedPrefix = singlePass.substring(0, singlePass.indexOf("\nOutput EVERY requested unlocked section"));
        assertTrue(recovery.startsWith(sharedPrefix), "Recovery must reuse the exact Block 1 + Block 2 body (cache parity)");
        assertTrue(recovery.contains("COMPLETE INSTRUMENT SHELL"), "Recovery must carry the full skeleton");
        assertTrue(recovery.contains("END-OF-SIBLING"), "Sibling drafted in this run must be passed in full, not truncated");
        assertFalse(recovery.contains("STALE PRIOR RUN TEXT"), "Stale unlocked text from a prior run must never be shown");
        assertFalse(singlePass.contains("STALE PRIOR RUN TEXT"));
        assertTrue(recovery.contains("Output ONLY `<<<BLOCK:" + K2 + ">>>`"));
        assertEquals("2. Recovered grounds.", done.getGeneratedAiBlocks().get(K2));
        assertTrue(done.getVerificationReport().incompleteSections().isEmpty());
    }

    @Test
    @DisplayName("M2+M3: undelimited recovery output is rejected and the section is reported, not silently COMPLETED")
    void undelimitedRecoveryIsRejectedAndReported() {
        HybridTemplateDraftService service = createService(null);
        newBailDraft(service);
        service.updateAiBlockManually(workspaceId, draftId, clerkUserId, K2, "OLD GROUNDS", false);
        stubReasoning(
                "<<<BLOCK:" + K1 + ">>>\n1. Facts.\n<<<END_BLOCK>>>\n<<<BLOCK:" + K3 + ">>>\n3. Prayer.\n<<<END_BLOCK>>>",
                "Sure! Here is the grounds section you asked for: 2. Grounds.");

        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

        assertEquals(DraftPopulationStatus.COMPLETED, done.getPopulationStatus());
        assertEquals("OLD GROUNDS", done.getGeneratedAiBlocks().get(K2), "Commentary must never be written into the filing");
        assertFalse(done.getRenderedMarkdown().contains("Sure! Here is"));
        List<String> incomplete = done.getVerificationReport().incompleteSections();
        assertEquals(1, incomplete.size());
        assertTrue(incomplete.get(0).contains("[" + K2 + "]") && incomplete.get(0).contains("did not return"));

        DraftHealthService health = new DraftHealthService(workspaceRepository, draftRepository, null, null, null, registryService, null);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(done));
        DraftHealthReportDTO report = health.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        DraftHealthReportDTO.DraftHealthIssue issue = report.checks().stream()
                .filter(c -> "INCOMPLETE_AI_SECTIONS".equals(c.code())).findFirst().orElseThrow();
        assertEquals("MEDIUM", issue.severity());
        assertTrue(issue.affectedItems().get(0).contains(K2));
    }

    @Test
    @DisplayName("L1: the single retry appends a strict delimiter reminder")
    void retryCarriesDelimiterReminder() {
        HybridTemplateDraftService service = createService(null);
        newBailDraft(service);
        ArgumentCaptor<String> prompts = stubReasoning(
                "no markers at all",
                "<<<BLOCK:" + K1 + ">>>\n1. A\n<<<END_BLOCK>>><<<BLOCK:" + K2 + ">>>\n2. B\n<<<END_BLOCK>>><<<BLOCK:" + K3 + ">>>\n3. C\n<<<END_BLOCK>>>");

        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

        assertEquals(DraftPopulationStatus.COMPLETED, done.getPopulationStatus());
        assertEquals(2, prompts.getAllValues().size());
        assertFalse(prompts.getAllValues().get(0).contains("STRICT FORMAT REMINDER"));
        assertTrue(prompts.getAllValues().get(1).contains("STRICT FORMAT REMINDER"));
        assertTrue(prompts.getAllValues().get(1).startsWith(prompts.getAllValues().get(0)), "Retry keeps the cached prefix");
    }

    // ---------------------------------------------------------------- H3 run ownership

    @Test
    @DisplayName("H3: a run whose draft was FAILED by the watchdog mid-flight never commits and never overwrites the verdict")
    void supersededRunNeverCommits() {
        HybridTemplateDraftService service = createService(null);
        WorkspaceDraft draft = newBailDraft(service);
        AtomicInteger locks = new AtomicInteger();
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenAnswer(inv -> {
                    if (locks.getAndIncrement() == 1) {
                        // Between Tx1 and Tx2 the stale watchdog marked the draft FAILED.
                        draft.setPopulationStatus(DraftPopulationStatus.FAILED);
                        draft.setPopulationError("Draft population timed out (>20 minutes); retryable.");
                    }
                    return Optional.of(draft);
                });
        int versionBefore = draft.getVersion();
        stubReasoning("<<<BLOCK:" + K1 + ">>>\n1. A\n<<<END_BLOCK>>><<<BLOCK:" + K2 + ">>>\n2. B\n<<<END_BLOCK>>><<<BLOCK:" + K3 + ">>>\n3. C\n<<<END_BLOCK>>>");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(DraftPopulationStatus.FAILED, draft.getPopulationStatus());
        assertEquals("Draft population timed out (>20 minutes); retryable.", draft.getPopulationError());
        assertEquals(versionBefore, draft.getVersion(), "Superseded output must not be committed");
        assertNotEquals("1. A", draft.getGeneratedAiBlocks().get(K1));
    }

    @Test
    @DisplayName("H3: provider errors are stored as a generic retryable message, not raw provider text")
    void rawProviderErrorIsNotPersisted() {
        HybridTemplateDraftService service = createService(null);
        WorkspaceDraft draft = newBailDraft(service);
        ChatClient.ChatClientRequestSpec req = mock(ChatClient.ChatClientRequestSpec.class, Answers.RETURNS_DEEP_STUBS);
        when(reasoningClient.prompt()).thenReturn(req);
        when(req.system(anyString())).thenReturn(req);
        when(req.user(anyString())).thenReturn(req);
        when(req.call()).thenThrow(new RuntimeException("401 Unauthorized: sk-live-secret-key"));

        assertThrows(RuntimeException.class, () -> service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null));

        assertEquals(DraftPopulationStatus.FAILED, draft.getPopulationStatus());
        assertEquals("AI drafting failed (RuntimeException); retryable.", draft.getPopulationError());
    }

    @Test
    @DisplayName("L5: async submit rejected by the executor releases POPULATING immediately and returns 503")
    void rejectedAsyncSubmitFailsFast() {
        ExecutorService shutDown = Executors.newSingleThreadExecutor();
        shutDown.shutdown();
        HybridTemplateDraftService service = createService(shutDown);
        WorkspaceDraft draft = newBailDraft(service);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.populateAiNarrativeBlocksAsync(workspaceId, draftId, clerkUserId, null));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        assertEquals(DraftPopulationStatus.FAILED, draft.getPopulationStatus());
        assertEquals("Drafting queue is busy; retryable.", draft.getPopulationError());
    }

    // ---------------------------------------------------------------- M7 refine guard

    @Test
    @DisplayName("M7: refine is refused while population runs")
    void refineRefusedWhilePopulating() {
        HybridTemplateDraftService service = createService(null);
        WorkspaceDraft draft = newBailDraft(service);
        draft.setPopulationStatus(DraftPopulationStatus.POPULATING);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.refineSingleAiBlock(workspaceId, draftId, clerkUserId, K2, "tighten", false));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verifyNoInteractions(conversationClient);
    }

    @Test
    @DisplayName("M7: a manual edit made while refine runs is kept; the refine output is discarded with 409")
    void refineNeverOverwritesMidFlightEdit() {
        HybridTemplateDraftService service = createService(null);
        WorkspaceDraft draft = newBailDraft(service);
        AtomicInteger locks = new AtomicInteger();
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenAnswer(inv -> {
                    if (locks.getAndIncrement() == 1) {
                        List<DocumentBlock> updated = new ArrayList<>();
                        for (DocumentBlock b : draft.getDocumentBlocks()) {
                            updated.add(K2.equals(b.aiBlockKey())
                                    ? b.withManualEdit("ADVOCATE EDIT DURING REFINE", "ADVOCATE EDIT DURING REFINE", false)
                                    : b);
                        }
                        draft.setDocumentBlocks(updated);
                        draft.getGeneratedAiBlocks().put(K2, "ADVOCATE EDIT DURING REFINE");
                    }
                    return Optional.of(draft);
                });
        stubReasoning("<<<BLOCK:" + K2 + ">>>\nREFINED TEXT\n<<<END_BLOCK>>>");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.refineSingleAiBlock(workspaceId, draftId, clerkUserId, K2, "tighten", true));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("ADVOCATE EDIT DURING REFINE", draft.getGeneratedAiBlocks().get(K2));
        assertFalse(draft.isAiBlockLocked(K2));
    }

    // ---------------------------------------------------------------- H1 / H1b prompt wording

    @Test
    @DisplayName("H1/H1b: static prompt carries the signed-off transition and pleading wording and nothing dynamic")
    void staticPromptCarriesSignedOffLegalWording() {
        String p = HybridTemplateDraftService.STATIC_DRAFTING_SYSTEM_PROMPT;
        assertTrue(p.contains("BNS s.358, read with s.6 General Clauses Act"));
        assertTrue(p.contains("even if the FIR or offence predates it"));
        assertTrue(p.contains("(BNSS s.531(2)(a))"));
        assertTrue(p.contains("(BSA s.170(2))"));
        assertTrue(p.contains("Never supply one from memory"));
        assertTrue(p.contains("[FILL: date of alleged offence]"));
        assertTrue(p.contains("Do not cite Order VI CPC in criminal, writ, consumer, arbitration or other non-CPC filings"));
        assertTrue(p.contains("dates, sums and numbers in figures and in words"));
        assertTrue(p.contains("draft numbered clauses only"));
        assertTrue(p.contains("COUNSEL-SELECTED") && p.contains("OPTIONAL AUTO-RETRIEVED"));
        assertFalse(p.contains("Section 531 BNSS parity"), "Old 'parity' wording must be gone");
        assertFalse(p.contains("(or vice versa)"));
        assertFalse(p.contains("{{") || p.contains("%s"), "System prompt must stay free of dynamic interpolation");
    }

    // ---------------------------------------------------------------- M3 report compatibility

    @Test
    @DisplayName("M3: reports stored before incompleteSections existed still deserialize")
    void legacyVerificationReportJsonDeserializes() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        String legacyJson = """
                {"unverifiedCitationsStripped":0,"strippedCitations":[],"unverifiedDocumentsFlagged":0,
                 "flaggedDocuments":[],"citedAuthorityIds":["a1"],"negativeTreatmentAlerts":[],
                 "verifiedAt":"2026-12-01T10:00:00Z"}
                """;
        DraftVerificationReport legacy = mapper.readValue(legacyJson, DraftVerificationReport.class);
        assertEquals(List.of("a1"), legacy.citedAuthorityIds());
        assertTrue(legacy.incompleteSections().isEmpty());

        DraftVerificationReport roundTrip = mapper.readValue(mapper.writeValueAsString(new DraftVerificationReport(
                0, List.of(), 0, List.of(), List.of(), List.of(), Instant.parse("2026-12-01T10:00:00Z"), List.of("x [k]: y"))),
                DraftVerificationReport.class);
        assertEquals(List.of("x [k]: y"), roundTrip.incompleteSections());
    }
}
