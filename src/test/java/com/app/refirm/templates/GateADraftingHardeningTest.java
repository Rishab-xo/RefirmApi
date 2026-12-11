package com.app.refirm.templates;

import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer.FirewallAuditResult;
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
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.StructuredDocumentSummary;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.fasterxml.jackson.databind.ObjectMapper;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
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
        String sharedPrefix = singlePass.substring(0, singlePass.indexOf("\nBefore drafting any filing text, emit "));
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
        assertTrue(p.contains("figures and in words once") && p.contains("NEVER spell out calendar dates"));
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
                0, List.of(), 0, List.of(), List.of(), List.of(), Instant.parse("2026-12-01T10:00:00Z"),
                List.of("x [k]: y"), List.of("Sanjay Chandra v. CBI"))),
                DraftVerificationReport.class);
        assertEquals(List.of("x [k]: y"), roundTrip.incompleteSections());
        assertTrue(legacy.unverifiedAuthoritiesFlagged().isEmpty());
        assertEquals(List.of("Sanjay Chandra v. CBI"), roundTrip.unverifiedAuthoritiesFlagged());

        String m3Json = """
                {"unverifiedCitationsStripped":0,"strippedCitations":[],"unverifiedDocumentsFlagged":0,
                 "flaggedDocuments":[],"citedAuthorityIds":["a1"],"negativeTreatmentAlerts":[],
                 "verifiedAt":"2026-12-01T10:00:00Z","incompleteSections":["x [k]: y"]}
                """;
        DraftVerificationReport m3 = mapper.readValue(m3Json, DraftVerificationReport.class);
        assertEquals(List.of("x [k]: y"), m3.incompleteSections());
        assertTrue(m3.unverifiedAuthoritiesFlagged().isEmpty());
    }

    // ---------------------------------------------------------------- Gate A Item 1: Unverified authority firewall

    @Test
    @DisplayName("Item 1: Tier B authority outside allowed set is kept, badged once, idempotent, and flagged; allowed & fabricated behave properly")
    void firewallFlagsTierBWithoutStrippingAndPreventsDoubleBadging() {
        AuthorityFirewallSanitizer sanitizer = new AuthorityFirewallSanitizer();
        String input = "Reliance is placed on Sanjay Chandra v. CBI, (2012) 1 SCC 40 for bail jurisprudence.";

        // Empty allowed set -> kept, badged, listed in unverifiedAuthoritiesFlagged
        FirewallAuditResult emptyAllowed = sanitizer.auditAndSanitizeMarkdown(input, List.of(), List.of(), List.of());
        assertTrue(emptyAllowed.cleanedText().contains("Sanjay Chandra v. CBI"));
        assertTrue(emptyAllowed.cleanedText().contains("(2012) 1 SCC 40"));
        assertTrue(emptyAllowed.cleanedText().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));
        assertFalse(emptyAllowed.unverifiedAuthoritiesFlagged().isEmpty());
        assertEquals(0, emptyAllowed.unverifiedCitationsStripped());

        // Unrelated allowed set -> still flagged
        VerifiedPrecedentAuthority unrelated = new VerifiedPrecedentAuthority(
                "auth_other", "K.S. Puttaswamy v. Union of India (2017) 10 SCC 1",
                List.of("Privacy"), "Ratio", "VERIFIED_CORPUS");
        FirewallAuditResult unrelatedAllowed = sanitizer.auditAndSanitizeMarkdown(
                input, List.of(), List.of(unrelated), List.of());
        assertTrue(unrelatedAllowed.cleanedText().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));
        assertFalse(unrelatedAllowed.unverifiedAuthoritiesFlagged().isEmpty());

        // Same text in allowed set -> neither badged nor flagged
        VerifiedPrecedentAuthority allowedSameText = new VerifiedPrecedentAuthority(
                "auth_sc", "Sanjay Chandra v. CBI, (2012) 1 SCC 40",
                List.of("Bail"), "Bail is the rule", "VERIFIED_CORPUS");
        FirewallAuditResult allowedResult = sanitizer.auditAndSanitizeMarkdown(
                input, List.of(), List.of(allowedSameText), List.of());
        assertFalse(allowedResult.cleanedText().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));
        assertTrue(allowedResult.unverifiedAuthoritiesFlagged().isEmpty());

        // Fabricated citation -> still stripped and NOT placed in unverifiedAuthoritiesFlagged
        FirewallAuditResult fabricated = sanitizer.auditAndSanitizeMarkdown(
                "See Fake Corp v. State of XYZ (2099) 99 SCC 999.", List.of(), List.of(), List.of());
        assertTrue(fabricated.unverifiedCitationsStripped() >= 1);
        assertTrue(fabricated.cleanedText().contains("[Authority citation withheld - unverified placeholder]"));
        assertTrue(fabricated.unverifiedAuthoritiesFlagged().isEmpty());

        // Text already carrying badge or "(verify pin-cite before hearing)" is NOT double-badged
        FirewallAuditResult reRun = sanitizer.auditAndSanitizeMarkdown(
                emptyAllowed.cleanedText(), List.of(), List.of(), List.of());
        assertEquals(emptyAllowed.cleanedText(), reRun.cleanedText(), "Re-running firewall must be idempotent (no double-badging)");

        String alreadyBadgedBracket = "Held in Sanjay Chandra v. CBI " + AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED + ".";
        FirewallAuditResult bracketResult = sanitizer.auditAndSanitizeMarkdown(
                alreadyBadgedBracket, List.of(), List.of(), List.of());
        assertEquals(alreadyBadgedBracket, bracketResult.cleanedText());
        assertTrue(bracketResult.unverifiedAuthoritiesFlagged().stream()
                .anyMatch(s -> s.contains("Sanjay Chandra v. CBI")));

        String alreadyPinCiteHint = "Held in Sanjay Chandra v. CBI, (2012) 1 SCC 40 (verify pin-cite before hearing).";
        FirewallAuditResult pinHintResult = sanitizer.auditAndSanitizeMarkdown(
                alreadyPinCiteHint, List.of(), List.of(), List.of());
        assertEquals(alreadyPinCiteHint, pinHintResult.cleanedText());
    }

    @Test
    @DisplayName("Item 1 e2e: unverified citation from stubbed model is stored on verificationReport and logged in telemetry")
    void endToEndDraftFlagsUnverifiedAuthorityInReportAndTelemetry() {
        Logger logger = (Logger) LoggerFactory.getLogger(HybridTemplateDraftService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            HybridTemplateDraftService service = createService(null);
            newBailDraft(service);
            stubReasoning("""
                    <<<BLOCK:procedural_history_and_prior_orders>>>
                    1. Applicant relies on Sanjay Chandra v. CBI, (2012) 1 SCC 40.
                    <<<END_BLOCK>>>
                    <<<BLOCK:grounds_under_sec483_bnss>>>
                    2. Bail is the rule.
                    <<<END_BLOCK>>>
                    <<<BLOCK:undertakings_and_prayer_sec483>>>
                    3. Enlarge the applicant on bail.
                    <<<END_BLOCK>>>""");

            WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);

            assertNotNull(done.getVerificationReport());
            List<String> flagged = done.getVerificationReport().unverifiedAuthoritiesFlagged();
            assertFalse(flagged.isEmpty());
            assertTrue(flagged.stream().anyMatch(s -> s.contains("Sanjay Chandra v. CBI")));
            assertTrue(done.getRenderedMarkdown().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));

            String telemetry = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .filter(msg -> msg.contains("Single-pass Terra drafting telemetry"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Telemetry INFO log was not emitted"));
            assertTrue(telemetry.contains("unverifiedAuthorities=" + flagged.size()),
                    "Telemetry must report unverifiedAuthorities count, got: " + telemetry);
        } finally {
            logger.detachAppender(appender);
        }
    }

    // ---------------------------------------------------------------- Gate A Item 3: Police station normalizer

    @Test
    @DisplayName("Item 3: police_station normalizer strips standalone tokens and handles 480/482 MANUAL init & updates")
    void policeStationNormalizerAndManualPaths() {
        assertEquals("Shivajinagar, Pune", TemplateFactResolver.normalizePoliceStationValue("Shivajinagar Police Station, Pune"));
        assertEquals("Kotwali", TemplateFactResolver.normalizePoliceStationValue("P.S. Kotwali"));
        assertEquals("Shivajinagar", TemplateFactResolver.normalizePoliceStationValue("Police Station Shivajinagar"));
        assertEquals("Upsala Road", TemplateFactResolver.normalizePoliceStationValue("Upsala Road"));
        assertNull(TemplateFactResolver.normalizePoliceStationValue("Police Station"));
        assertNull(TemplateFactResolver.normalizePoliceStationValue("PS"));
        assertNull(TemplateFactResolver.normalizePoliceStationValue("P.S."));

        HybridTemplateDraftService service = createService(null);
        // MANUAL path on bnss_sec480_regular_bail (police_station has ledgerSourceKey = MANUAL)
        WorkspaceDraft bail480 = service.initializeDraft(
                workspaceId, clerkUserId, "bnss_sec480_regular_bail",
                Map.of("police_station", "P.S. Kotwali", "fir_number", "123/2026", "arrest_date", "01 Nov 2026")
        );
        bail480.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(bail480));

        assertEquals("Kotwali", bail480.getFilledParticulars().get("police_station"));
        assertTrue(bail480.getRenderedMarkdown().contains("PS Kotwali"));
        assertFalse(bail480.getRenderedMarkdown().contains("P.S."));

        WorkspaceDraft updated = service.updateParticulars(
                workspaceId, draftId, clerkUserId,
                Map.of("police_station", "Shivajinagar Police Station, Pune")
        );
        assertEquals("Shivajinagar, Pune", updated.getFilledParticulars().get("police_station"));
        assertTrue(updated.getRenderedMarkdown().contains("OF POLICE STATION Shivajinagar, Pune."));
        assertFalse(updated.getRenderedMarkdown().contains("Police Station Shivajinagar Police Station"));

        // Blank after stripping token -> treated as unresolved ([FILL: Police Station])
        WorkspaceDraft cleared = service.updateParticulars(
                workspaceId, draftId, clerkUserId,
                Map.of("police_station", "Police Station")
        );
        assertFalse(cleared.getFilledParticulars().containsKey("police_station"));
        assertTrue(cleared.getMissingParticularKeys().contains("police_station"));
        assertTrue(cleared.getRenderedMarkdown().contains("[FILL: Police Station]"));
    }

    @Test
    @DisplayName("Gate A Polish: AuthorityFirewallSanitizer canonicalizes versus/v. & S.C.R. and never splices mid-word")
    void authorityFirewallCanonicalizesNeonVersusAndNeverSplicesMidWord() {
        AuthorityFirewallSanitizer sanitizer = new AuthorityFirewallSanitizer();
        VerifiedPrecedentAuthority neonSushila = new VerifiedPrecedentAuthority(
                "2020_INSC_106",
                "SUSHILA AGGARWAL AND OTHERS versus STATE (NCT OF DELHI) AND ANOTHER ([2020] 2 S.C.R. 1)",
                List.of(),
                "Constitution Bench anticipatory bail principles.",
                "PINNED_SAVED_AUTHORITY",
                "GOOD_LAW",
                0
        );

        String verifiedInput = "Relying on Sushila Aggarwal and Others v. State (NCT of Delhi) and Another, [2020] 2 S.C.R. 1, the Applicant is entitled to protection.";
        AuthorityFirewallSanitizer.FirewallAuditResult verifiedAudit = sanitizer.auditAndSanitizeMarkdown(
                verifiedInput, List.of(), List.of(neonSushila), List.of()
        );
        assertEquals(0, verifiedAudit.unverifiedAuthoritiesFlagged().size(),
                "Canonical Neon 'versus' title + [2020] 2 S.C.R. 1 must match cleanly: " + verifiedAudit.unverifiedAuthoritiesFlagged());
        assertFalse(verifiedAudit.cleanedText().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));
        assertTrue(AuthorityFirewallSanitizer.matchesAllowedAuthority(verifiedInput, neonSushila.caseTitleAndCitation()));

        String unverifiedInput = "In Ramesh Kumar v. State of Nowhere, [2024] 1 S.C.R. 99, the Court held otherwise.";
        AuthorityFirewallSanitizer.FirewallAuditResult flaggedAudit = sanitizer.auditAndSanitizeMarkdown(
                unverifiedInput, List.of(), List.of(neonSushila), List.of()
        );
        assertFalse(flaggedAudit.unverifiedAuthoritiesFlagged().isEmpty(),
                "Real-looking unverified citation must be flagged: " + flaggedAudit);
        assertFalse(flaggedAudit.cleanedText().contains("Ram [Verify"), "Mid-word split detected: " + flaggedAudit.cleanedText());
        assertFalse(flaggedAudit.cleanedText().contains("Now [Verify"), "Mid-word split detected: " + flaggedAudit.cleanedText());
        assertTrue(flaggedAudit.cleanedText().contains("[2024] 1 S.C.R. 99 " + AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED),
                "Verify badge must be placed after the complete citation token: " + flaggedAudit.cleanedText());
    }

    @Test
    @DisplayName("Launch Hardening: scanner filename fallback, optional __draft_plan strip-and-store, and REPLIES_DEFENSE annexure gating")
    void scannerFilenameFallbackDraftPlanCaptureAndRepliesDefenseAnnexures() {
        WorkspaceDocument whatsappImg = new WorkspaceDocument();
        whatsappImg.setDocumentId(UUID.randomUUID());
        whatsappImg.setFileName("WhatsApp Image 2026-12-01.jpg");
        whatsappImg.setDocumentType(DocumentType.INVOICE_RECEIPT);
        whatsappImg.setStructuredSummary(new StructuredDocumentSummary(
                DocumentType.INVOICE_RECEIPT,
                "Invoice 42",
                "Tax Invoice INV-42 dated 10.12.2024 for steel supply of Rs. 18,50,000",
                List.of(), List.of(), List.of(), null
        ));
        WorkspaceDocument scanDoc = new WorkspaceDocument();
        scanDoc.setDocumentId(UUID.randomUUID());
        scanDoc.setFileName("scan_001.pdf");
        scanDoc.setDocumentType(DocumentType.EVIDENCE_OTHER);

        String imgParticular = HybridTemplateDraftService.formatAnnexureParticulars(whatsappImg, 1);
        String scanParticular = HybridTemplateDraftService.formatAnnexureParticulars(scanDoc, 2);
        assertFalse(imgParticular.contains("WhatsApp") || imgParticular.contains(".jpg"), "Generic WhatsApp filename must not leak: " + imgParticular);
        assertTrue(imgParticular.contains("Invoice / Payment Receipt") && imgParticular.contains("Tax Invoice INV-42"), imgParticular);
        assertFalse(scanParticular.contains("scan_001") || scanParticular.contains(".pdf"), scanParticular);
        assertTrue(scanParticular.startsWith("True copy of "), scanParticular);

        // __draft_plan capture + stripping + zero extra retries when omitted; REPLIES_DEFENSE annexurePrefix="R-" gets LIST OF ANNEXURES
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of(whatsappImg));
        HybridTemplateDraftService service = createService(null);
        WorkspaceDraft wsDraft = service.initializeDraft(workspaceId, clerkUserId, "written_statement_opposite_party", Map.of());
        wsDraft.setDraftId(draftId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(wsDraft));

        stubReasoning("""
                <<<BLOCK:__draft_plan>>>
                Theory: Not a consumer u/s 2(7)(i). Relief: Dismiss with costs.
                <<<END_BLOCK>>>
                <<<BLOCK:preliminary_objections>>>
                1. The Complainant purchased the goods for commercial resale u/s 2(7)(i) (Annexure R-1).
                <<<END_BLOCK>>>
                <<<BLOCK:parawise_reply>>>
                2. Contents of para 1 are denied except matters of record.
                <<<END_BLOCK>>>
                <<<BLOCK:defense_and_counter_narrative>>>
                3. The Opposite Party complied strictly with all warranty terms.
                <<<END_BLOCK>>>
                <<<BLOCK:prayer_dismissal>>>
                Wherefore the Opposite Party prays for dismissal of the complaint with costs.
                <<<END_BLOCK>>>""");

        WorkspaceDraft populated = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);
        assertEquals(DraftPopulationStatus.COMPLETED, populated.getPopulationStatus());
        assertNotNull(populated.getVerificationReport());
        assertTrue(populated.getVerificationReport().strategyPlan() != null
                && populated.getVerificationReport().strategyPlan().contains("Not a consumer"));
        assertFalse(populated.getRenderedMarkdown().contains("__draft_plan"));
        assertFalse(populated.getRenderedMarkdown().contains("Theory: Not a consumer"));
        assertTrue(populated.getRenderedMarkdown().contains("LIST OF ANNEXURES"), "REPLIES_DEFENSE pleading with annexurePrefix R- must append LIST OF ANNEXURES");
        assertTrue(populated.getRenderedMarkdown().contains("Annexure R-1"));

        // Optional omission of __draft_plan triggers ZERO retries
        WorkspaceDraft noPlanDraft = service.initializeDraft(workspaceId, clerkUserId, "written_statement_opposite_party", Map.of());
        UUID noPlanId = UUID.randomUUID();
        noPlanDraft.setDraftId(noPlanId);
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(noPlanId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(noPlanDraft));
        ArgumentCaptor<String> calls = stubReasoning("""
                <<<BLOCK:preliminary_objections>>>
                1. Preliminary objection.
                <<<END_BLOCK>>>
                <<<BLOCK:parawise_reply>>>
                2. Parawise reply.
                <<<END_BLOCK>>>
                <<<BLOCK:defense_and_counter_narrative>>>
                3. Affirmative defense.
                <<<END_BLOCK>>>
                <<<BLOCK:prayer_dismissal>>>
                Prayed for dismissal.
                <<<END_BLOCK>>>""");
        WorkspaceDraft populatedNoPlan = service.populateAiNarrativeBlocks(workspaceId, noPlanId, clerkUserId, null);
        assertEquals(DraftPopulationStatus.COMPLETED, populatedNoPlan.getPopulationStatus());
        assertEquals(1, calls.getAllValues().size(), "Omitting optional __draft_plan must trigger ZERO fallback retries");
        assertNull(populatedNoPlan.getVerificationReport().strategyPlan());
    }

    @Test
    @DisplayName("Surgical Patch: LaTeX stripper unwraps math sub-sections & % while preserving USD amounts, and Block 2 requests __draft_plan first")
    void latexMathStripperPreservesUsdAndBlock2RequestsDraftPlanFirst() {
        String unwrapped = HybridTemplateDraftService.stripInlineLatexMath(
                "Under Section $2(7)(i)$ and Section $3(1)(r)$, interest is $18\\%$ under Section $107(6)$ for Invoice of $500 and freight of $200 or USD $1,200."
        );
        assertTrue(unwrapped.contains("Section 2(7)(i)"), unwrapped);
        assertTrue(unwrapped.contains("Section 3(1)(r)"), unwrapped);
        assertTrue(unwrapped.contains("18%"), unwrapped);
        assertTrue(unwrapped.contains("Section 107(6)"), unwrapped);
        assertTrue(unwrapped.contains("Invoice of $500 and freight of $200"), "Multi-dollar USD prose must stay untouched: " + unwrapped);
        assertTrue(unwrapped.contains("USD $1,200"), "Single USD currency must stay untouched: " + unwrapped);

        // Verify prompt carries __draft_plan FIRST in Block 2 list and bans LaTeX delimiters
        assertTrue(HybridTemplateDraftService.STATIC_DRAFTING_SYSTEM_PROMPT.contains("LaTeX"));
        HybridTemplateDraftService service = createService(null);
        newBailDraft(service);
        ArgumentCaptor<String> promptCaptor = stubReasoning(
                "<<<BLOCK:" + K1 + ">>>\n1. Facts u/s $482(1)$ BNSS.\n<<<END_BLOCK>>>\n"
                        + "<<<BLOCK:" + K2 + ">>>\n2. Grounds with USD $500 and $200 bail surety.\n<<<END_BLOCK>>>\n"
                        + "<<<BLOCK:" + K3 + ">>>\n3. Prayer.\n<<<END_BLOCK>>>"
        );
        WorkspaceDraft done = service.populateAiNarrativeBlocks(workspaceId, draftId, clerkUserId, null);
        String prompt = promptCaptor.getValue();
        assertTrue(prompt.contains("[__draft_plan, " + K1), "Block 2 must request __draft_plan first in ordered keys: " + prompt);
        assertEquals(1, promptCaptor.getAllValues().size(), "Zero retries when __draft_plan is absent");
        assertTrue(done.getGeneratedAiBlocks().get(K1).contains("482(1) BNSS"));
        assertTrue(done.getGeneratedAiBlocks().get(K2).contains("USD $500 and $200"));
    }
}
