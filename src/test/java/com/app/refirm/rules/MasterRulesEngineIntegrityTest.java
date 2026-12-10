package com.app.refirm.rules;

import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.rules.evaluation.PecuniarySpecification;
import com.app.refirm.rules.evaluation.PhysicalSizeSpecification;
import com.app.refirm.rules.evaluation.StatuteRuleEvaluator;
import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.rules.model.MaintainabilityBarRule;
import com.app.refirm.rules.model.StatuteRule;
import com.app.refirm.rules.registry.StatuteRegistry;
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
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.ResolvedForum;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.triage.domain.StatuteType;
import com.app.refirm.triage.pipeline.impl.DslForumResolver;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@DisplayName("Step A Integrity Gate: master_rules_engine, pari_materia_crosswalk, okf-bundles & Drafting Bar Wiring")
class MasterRulesEngineIntegrityTest {

    private static ObjectMapper objectMapper;
    private static StatuteRegistry statuteRegistry;
    private static LegalRetrievalService legalRetrievalService;
    private static PariMateriaCrosswalkService crosswalkService;
    private static JsonNode rawRoot;

    @BeforeAll
    static void setUpAll() throws Exception {
        objectMapper = new ObjectMapper();
        statuteRegistry = new StatuteRegistry(objectMapper);
        statuteRegistry.loadRules();

        StatuteRuleEvaluator evaluator = new StatuteRuleEvaluator(
                List.of(new PecuniarySpecification(), new PhysicalSizeSpecification())
        );
        legalRetrievalService = new LegalRetrievalService(statuteRegistry, evaluator);
        legalRetrievalService.initializeCache();

        crosswalkService = new PariMateriaCrosswalkService(objectMapper);
        crosswalkService.init();

        try (InputStream is = new ClassPathResource("master_rules_engine.json").getInputStream()) {
            rawRoot = objectMapper.readTree(is);
        }
    }

    @Test
    @DisplayName("1. Zero min > max inversions and zero divergent duplicate statutes across domains")
    void zeroMinMaxInversionsAndZeroDivergentDuplicates() {
        Map<String, List<Map.Entry<String, StatuteRule>>> byKey = new LinkedHashMap<>();

        for (LegalDomain domain : LegalDomain.values()) {
            if (domain == LegalDomain.UNKNOWN) continue;
            Map<String, StatuteRule> rules = statuteRegistry.findByDomainIncludingRepealed(domain);
            for (Map.Entry<String, StatuteRule> entry : rules.entrySet()) {
                StatuteRule rule = entry.getValue();
                assertNotNull(rule, "Null rule for " + domain + "::" + entry.getKey());

                if (rule.pecuniaryJurisdiction() != null) {
                    Double min = rule.pecuniaryJurisdiction().minimumThreshold();
                    Double max = rule.pecuniaryJurisdiction().maximumThreshold();
                    if (Boolean.TRUE.equals(rule.pecuniaryJurisdiction().hasLimit())) {
                        boolean hasAnyBound = min != null || max != null
                                || (rule.pecuniaryJurisdiction().tribunalTiers() != null && !rule.pecuniaryJurisdiction().tribunalTiers().isEmpty())
                                || (rule.pecuniaryJurisdiction().geographicTiers() != null && !rule.pecuniaryJurisdiction().geographicTiers().isEmpty());
                        assertTrue(hasAnyBound, "has_limit=true without any threshold/tier on " + domain + "::" + entry.getKey());
                    }
                    if (min != null && max != null) {
                        assertTrue(min <= max, "min > max inversion on " + domain + "::" + entry.getKey() + " (" + min + " > " + max + ")");
                    }
                    if (rule.pecuniaryJurisdiction().tribunalTiers() != null) {
                        rule.pecuniaryJurisdiction().tribunalTiers().forEach(tier -> {
                            if (tier.minimumThreshold() != null && tier.maximumThreshold() != null) {
                                assertTrue(tier.minimumThreshold() <= tier.maximumThreshold(),
                                        "Tier min > max on " + entry.getKey());
                            }
                        });
                    }
                }
                byKey.computeIfAbsent(entry.getKey(), k -> new ArrayList<>())
                        .add(Map.entry(domain.name(), rule));
            }
        }

        for (Map.Entry<String, List<Map.Entry<String, StatuteRule>>> e : byKey.entrySet()) {
            List<Map.Entry<String, StatuteRule>> copies = e.getValue();
            if (copies.size() > 1) {
                StatuteRule first = copies.get(0).getValue();
                for (int i = 1; i < copies.size(); i++) {
                    StatuteRule other = copies.get(i).getValue();
                    assertEquals(first.pecuniaryJurisdiction(), other.pecuniaryJurisdiction(),
                            "Divergent pecuniaryJurisdiction across domains for " + e.getKey());
                    assertEquals(first.jurisdictionalRouting(), other.jurisdictionalRouting(),
                            "Divergent jurisdictionalRouting across domains for " + e.getKey());
                    assertEquals(first.statutoryPreconditions(), other.statutoryPreconditions(),
                            "Divergent statutoryPreconditions across domains for " + e.getKey());
                }
            }
        }
    }

    @Test
    @DisplayName("2. Every non-empty section_ids across all maintainability_and_bar_checks resolves on disk in okf-bundles")
    void allBarRuleSectionIdsResolveOnDisk() {
        List<String> unresolved = new ArrayList<>();
        int checkedCount = 0;

        Iterator<Map.Entry<String, JsonNode>> domains = rawRoot.fields();
        while (domains.hasNext()) {
            Map.Entry<String, JsonNode> domEntry = domains.next();
            String domKey = domEntry.getKey();
            List<MaintainabilityBarRule> bars = "CROSS_CUTTING".equalsIgnoreCase(domKey)
                    ? statuteRegistry.getCrossCuttingBarRules()
                    : statuteRegistry.getMaintainabilityBarRules(domKey);
            for (MaintainabilityBarRule bar : bars) {
                for (String secId : bar.sectionIds()) {
                    checkedCount++;
                    String primaryDom = "CROSS_CUTTING".equalsIgnoreCase(domKey) ? null : domKey;
                    Optional<LegalRetrievalService.StatuteFile> resolved =
                            legalRetrievalService.resolveFromCatalog(bar.actName(), secId, primaryDom);
                    if (resolved.isEmpty()) {
                        unresolved.add(domKey + "::" + bar.ruleId() + " -> " + bar.actName() + "/" + secId);
                    }
                }
            }
        }

        assertTrue(checkedCount >= 70, "Expected >= 70 bar section_ids checked, got " + checkedCount);
        assertTrue(unresolved.isEmpty(), "Unresolved bar section_ids on disk: " + unresolved);
    }

    @Test
    @DisplayName("3. Verified thresholds, DV Act hygiene, repealed skip, and high-risk bar directives trigger")
    void verifiedThresholdsHygieneAndHighRiskBars() {
        StatuteRule ibc = statuteRegistry.getRule("The_Insolvency_and_Bankruptcy_Code_2016").orElseThrow();
        assertEquals(10_000_000.0, ibc.pecuniaryJurisdiction().minimumThreshold());

        StatuteRule rdb = statuteRegistry.getRule("The_Recovery_Of_Debts_And_Bankruptcy_Act_1993").orElseThrow();
        assertEquals(2_000_000.0, rdb.pecuniaryJurisdiction().minimumThreshold());
        assertNull(rdb.pecuniaryJurisdiction().maximumThreshold());

        StatuteRule cpa = statuteRegistry.getRule("The_Consumer_Protection_Act_2019").orElseThrow();
        assertEquals(Boolean.FALSE, cpa.jurisdictionalRouting().civilCourtsBarred());

        StatuteRule dv = statuteRegistry.getRule("The_Protection_of_Women_from_Domestic_Violence_Act_2005").orElseThrow();
        assertFalse(dv.toString().toLowerCase(Locale.ROOT).contains("adult male"),
                "DV Act rule must not contain struck-down 'adult male' restriction");

        assertFalse(statuteRegistry.findByDomain(LegalDomain.CIVIL_PROPERTY).containsKey("The_Land_Acquisition_Act_1894"));
        assertTrue(statuteRegistry.getRule("The_Land_Acquisition_Act_1894").orElseThrow().isRepealed());

        List<String> scstBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CRIMINAL,
                "Anticipatory bail under Section 482 BNSS in SC/ST Atrocities Act case"
        );
        assertTrue(scstBars.stream().anyMatch(d -> d.contains("18") && d.contains("SC/ST")));

        List<String> ndpsBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CRIMINAL,
                "Bail for commercial quantity contraband under Section 37 NDPS Act"
        );
        assertTrue(ndpsBars.stream().anyMatch(d -> d.contains("Section 37") && d.contains("NDPS")));

        List<String> pmlaBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CRIMINAL,
                "ECIR proceeds of crime bail application under Section 45 PMLA"
        );
        assertTrue(pmlaBars.stream().anyMatch(d -> d.contains("Section 45") && d.contains("PMLA")));

        List<String> arbBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY,
                "Petition under Section 34 challenging arbitral award after 3 months"
        );
        assertTrue(arbBars.stream().anyMatch(d -> d.contains("34(3)") && d.contains("3 months")));

        DslForumResolver forumResolver = new DslForumResolver(statuteRegistry);
        ResolvedForum cleanBanking = forumResolver.resolve(
                new ExtractedFacts(com.app.refirm.triage.domain.LegalDomain.BANKING, null, null, List.of(), List.of(), 5_000_000.0),
                "Mumbai"
        );
        assertFalse(cleanBanking.forumName().toLowerCase(Locale.ROOT).contains("chit"));

        ResolvedForum cleanEmployment = forumResolver.resolve(
                new ExtractedFacts(com.app.refirm.triage.domain.LegalDomain.EMPLOYMENT, null, null, List.of(), List.of(), 500_000.0),
                "Bengaluru"
        );
        assertFalse(cleanEmployment.forumName().toLowerCase(Locale.ROOT).contains("insurance court"));
    }

    @Test
    @DisplayName("4. HybridTemplateDraftService injects MANDATORY MAINTAINABILITY & STATUTORY BAR DIRECTIVES even when statutePack is pre-populated")
    void hybridTemplateDraftServiceInjectsBarDirectivesWithPrePopulatedStatutePack() {
        LegalWorkspaceRepository workspaceRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDraftRepository draftRepo = mock(WorkspaceDraftRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        PrecedentIndexRepository precedentRepo = mock(PrecedentIndexRepository.class);
        WorkspaceSavedAuthorityRepository savedRepo = mock(WorkspaceSavedAuthorityRepository.class);
        WorkspaceArgumentSheetRepository sheetRepo = mock(WorkspaceArgumentSheetRepository.class);
        WorkspaceContextNoteRepository noteRepo = mock(WorkspaceContextNoteRepository.class);
        ChatClient conversationClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        TemplateRegistryService tplRegistry = new TemplateRegistryService(objectMapper);
        tplRegistry.loadTemplates();

        ExecutorService directExec = mock(ExecutorService.class);
        when(directExec.submit(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return CompletableFuture.completedFuture(null);
        });

        UUID wsId = UUID.randomUUID();
        UUID drId = UUID.randomUUID();
        String userId = "user_bar_wiring_test";

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CRIMINAL);
        ws.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        ws.setLatestDraftingContext(new DraftingContext(
                "Bail in SC/ST Atrocities matter under Section 482 BNSS",
                null,
                List.of(new StatutePin(
                        "The Bharatiya Nagarik Suraksha Sanhita, 2023",
                        "Section 482",
                        StatuteType.OPERATIVE,
                        "Anticipatory Bail",
                        "Section 482 BNSS bail text."
                )),
                null
        ));

        when(workspaceRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(wsId, userId)).thenReturn(List.of());
        when(savedRepo.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(sheetRepo.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(noteRepo.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(draftRepo.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        HybridTemplateDraftService draftService = new HybridTemplateDraftService(
                workspaceRepo,
                draftRepo,
                docRepo,
                tplRegistry,
                new TemplateFactResolver(),
                new TemplateRenderer(),
                conversationClient,
                new DocumentIntegrityPromptFormatter(),
                null,
                false,
                null,
                precedentRepo,
                savedRepo,
                sheetRepo,
                noteRepo,
                null,
                legalRetrievalService,
                new AuthorityFirewallSanitizer(),
                new DomainStatuteFilter(),
                new ArgumentSheetPublicSanitizer(),
                new TemplateToBlockParser(),
                new DocumentBlockRenderer(),
                directExec,
                false
        );

        WorkspaceDraft draft = draftService.initializeDraft(wsId, userId, "bnss_sec483_regular_bail", Map.of());
        draft.setDraftId(drId);
        when(draftRepo.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(drId, wsId, userId)).thenReturn(Optional.of(draft));
        when(draftRepo.findByDraftIdAndWorkspaceIdAndClerkUserId(drId, wsId, userId)).thenReturn(Optional.of(draft));

        when(conversationClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("""
                        <<<BLOCK:procedural_history_and_prior_orders>>>
                        1. Applicant faces FIR No. 99/2026 and seeks anticipatory bail under Section 482 BNSS.
                        <<<END_BLOCK>>>
                        <<<BLOCK:grounds_under_sec483_bnss>>>
                        2. No prima facie case under SC/ST Atrocities Act Section 18 bar is made out.
                        <<<END_BLOCK>>>
                        <<<BLOCK:undertakings_and_prayer_sec483>>>
                        3. Applicant undertakes to cooperate with the investigation.
                        <<<END_BLOCK>>>
                        """);

        WorkspaceDraft populated = draftService.populateAiNarrativeBlocksAsync(
                wsId, drId, userId, "Address SC/ST Atrocities Act Section 18 bar in anticipatory bail grounds"
        );
        assertEquals(DraftPopulationStatus.COMPLETED, populated.getPopulationStatus());

        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(conversationClient.prompt().system(anyString()), atLeastOnce()).user(userPromptCaptor.capture());
        String sentPrompt = userPromptCaptor.getValue();

        assertTrue(sentPrompt.contains("### MANDATORY MAINTAINABILITY & STATUTORY BAR DIRECTIVES:"),
                "Block 1 must inject MANDATORY MAINTAINABILITY & STATUTORY BAR DIRECTIVES even when statutePack is pre-populated");
        assertTrue(sentPrompt.contains("SC/ST") && (sentPrompt.contains("Section 18") || sentPrompt.contains("Sections 18")),
                "Triggered SC/ST Section 18 bar directive must reach Terra prompt");
    }

    @Test
    @DisplayName("5. DraftHealthService docks -5 on unpaired 'Section 438 CrPC', docks 0 on paired citation, and catches shorthand")
    void draftHealthServiceTransitionalPenaltyAndPairing() {
        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDraftRepository draftRepo = mock(WorkspaceDraftRepository.class);
        UUID wsId = UUID.randomUUID();
        UUID drId = UUID.randomUUID();
        String userId = "user_health_pair_test";

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));

        TemplateRegistryService tplReg = new TemplateRegistryService(objectMapper);
        tplReg.loadTemplates();

        DraftHealthService healthService = new DraftHealthService(
                wsRepo, draftRepo, null, null, null, tplReg, crosswalkService
        );

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setDraftId(drId);
        draft.setWorkspaceId(wsId);
        draft.setClerkUserId(userId);
        draft.setTemplateId("bnss_sec483_regular_bail");
        draft.setMissingParticularKeys(List.of());
        draft.setDocumentBlocks(List.of(
                new DocumentBlock("b1", DocumentBlock.BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY,
                        "grounds", "Grounds", DocumentBlock.BlockAlign.LEFT, false,
                        DocumentBlock.BlockStatus.READY, "Text", "Text", List.of(), List.of(), Map.of())
        ));
        when(draftRepo.findByDraftIdAndWorkspaceIdAndClerkUserId(drId, wsId, userId)).thenReturn(Optional.of(draft));

        // Unpaired -> WARNING (-5)
        draft.setRenderedMarkdown("Application u/s 438 CrPC for pre-arrest bail.");
        var unpairedReport = healthService.evaluateDraftHealth(wsId, drId, userId);
        assertEquals(95, unpairedReport.score());
        assertEquals("NEEDS_ATTENTION", unpairedReport.overallStatus());
        assertEquals("WARNING", unpairedReport.checks().get(0).severity());

        // Shorthand comma-separated -> WARNING (-5) catching both 420 and 406
        draft.setRenderedMarkdown("FIR registered for offences under Sections 420, 406 IPC.");
        var multiReport = healthService.evaluateDraftHealth(wsId, drId, userId);
        assertEquals(95, multiReport.score());
        assertTrue(multiReport.checks().get(0).affectedItems().stream().anyMatch(s -> s.contains("318(4)")));
        assertTrue(multiReport.checks().get(0).affectedItems().stream().anyMatch(s -> s.contains("316(2)")));

        // Paired -> INFO (0 deduction, READY)
        draft.setRenderedMarkdown("Application under Section 438 CrPC (now Section 482 BNSS) for pre-arrest bail.");
        var pairedReport = healthService.evaluateDraftHealth(wsId, drId, userId);
        assertEquals(100, pairedReport.score());
        assertEquals("READY", pairedReport.overallStatus());

        // Multi-edge IPC:506 -> BNS 351(2) / 351(3)
        draft.setRenderedMarkdown("Accused allegedly extended threats under Section 506 IPC.");
        var multiEdgeReport = healthService.evaluateDraftHealth(wsId, drId, userId);
        assertEquals(95, multiEdgeReport.score());
        String itemsJoined = String.join(" | ", multiEdgeReport.checks().get(0).affectedItems());
        assertTrue(itemsJoined.contains("351(2)") && itemsJoined.contains("351(3)"),
                "Unpaired Section 506 IPC must display both BNS 351(2) and 351(3), got: " + itemsJoined);
    }

    @Test
    @DisplayName("6. Check-2 zero-false-fire on Fakeer Muhammad bail, IBC 10A trigger, and zero 65B/BSA dual-fire")
    void fakeerMuhammadZeroFalseFiresAndNo65bBsaDualFire() {
        List<String> fakeerBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CRIMINAL,
                "Application for Anticipatory Bail under Section 482 BNSS in FIR dated 12.12.2023. Accused Fakeer Muhammad submits there is unexplained delay in FIR and prays for interim relief and protection from arrest. Applicant is ready to furnish solvent surety."
        );
        assertTrue(fakeerBars.isEmpty(),
                "Ordinary BNSS s.482 anticipatory bail must trigger 0 bar directives, got: " + fakeerBars);

        // Positive SC/ST, IBC 10A, 65B (without BSA dual-fire), and BSA (without 65B dual-fire)
        List<String> scstSpecific = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CRIMINAL,
                "Bail in FIR registered under Section 3(1)(r) of SC/ST Atrocities Act."
        );
        assertTrue(scstSpecific.stream().anyMatch(d -> d.contains("SC/ST")));

        List<String> ibc10aBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CORPORATE,
                "Petition under Section 7 IBC for corporate default dated 10.01.2021."
        );
        assertTrue(ibc10aBars.stream().anyMatch(d -> d.contains("10A")),
                "IBC Section 10A blackout window must still trigger on 10.01.2021 default, got: " + ibc10aBars);

        List<String> sec65bOnly = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY,
                "Appeal against order dated 15.05.2026 challenging Section 65B certificate."
        );
        assertTrue(sec65bOnly.stream().anyMatch(d -> d.contains("65B")),
                "Explicit Section 65B query in 2026 must still trigger Section 65B directive");
        assertFalse(sec65bOnly.stream().anyMatch(d -> d.contains("63(4) of BSA")),
                "Section 65B certificate query must not dual-fire BSA Section 63, got: " + sec65bOnly);

        List<String> bsaOnly = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY,
                "WhatsApp messages and email records in 2025 dispute."
        );
        assertTrue(bsaOnly.stream().anyMatch(d -> d.contains("63(4) of BSA")),
                "2025 WhatsApp/email query must trigger BSA Section 63");
        assertFalse(bsaOnly.stream().anyMatch(d -> d.contains("1872")),
                "2025 WhatsApp/email query must not dual-fire Evidence Act 1872, got: " + bsaOnly);
    }

    @Test
    @DisplayName("7. HybridTemplateDraftService emits Annexure P-1 / R-1 per template annexurePrefix and maps P-1 provenance")
    void hybridTemplateDraftServiceRespectsCourtSpecificAnnexurePrefixes() {
        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDraftRepository drRepo = mock(WorkspaceDraftRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        PrecedentIndexRepository prefRepo = mock(PrecedentIndexRepository.class);
        WorkspaceSavedAuthorityRepository savedRepo = mock(WorkspaceSavedAuthorityRepository.class);
        WorkspaceArgumentSheetRepository sheetRepo = mock(WorkspaceArgumentSheetRepository.class);
        WorkspaceContextNoteRepository noteRepo = mock(WorkspaceContextNoteRepository.class);
        ChatClient client = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        TemplateRegistryService tplReg = new TemplateRegistryService(objectMapper);
        tplReg.loadTemplates();

        ExecutorService directExec = mock(ExecutorService.class);
        when(directExec.submit(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return CompletableFuture.completedFuture(null);
        });

        UUID wsId = UUID.randomUUID();
        String userId = "user_annexure_prefix_test";

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CRIMINAL);
        ws.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);

        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setDocumentId(UUID.randomUUID());
        doc.setWorkspaceId(wsId);
        doc.setClerkUserId(userId);
        doc.setFileName("FIR_Copy_2026.pdf");
        doc.setDocumentType(DocumentType.FIR_CHARGESHEET);
        doc.setIngestionStatus(IngestionStatus.READY);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(wsId, userId))
                .thenReturn(List.of(doc));
        when(savedRepo.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(sheetRepo.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(noteRepo.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(drRepo.save(any(WorkspaceDraft.class))).thenAnswer(inv -> inv.getArgument(0));

        HybridTemplateDraftService draftService = new HybridTemplateDraftService(
                wsRepo, drRepo, docRepo, tplReg, new TemplateFactResolver(), new TemplateRenderer(),
                client, new DocumentIntegrityPromptFormatter(), null, false, null,
                prefRepo, savedRepo, sheetRepo, noteRepo, null, legalRetrievalService,
                new AuthorityFirewallSanitizer(), new DomainStatuteFilter(), new ArgumentSheetPublicSanitizer(),
                new TemplateToBlockParser(), new DocumentBlockRenderer(), directExec, false
        );

        // A. Petitioner / Applicant pleading (bnss_sec482_anticipatory_bail) -> Annexure P-1 + provenance
        WorkspaceDraft bailDraft = draftService.initializeDraft(wsId, userId, "bnss_sec482_anticipatory_bail", Map.of());
        UUID bailDraftId = UUID.randomUUID();
        bailDraft.setDraftId(bailDraftId);
        when(drRepo.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(bailDraftId, wsId, userId)).thenReturn(Optional.of(bailDraft));
        when(drRepo.findByDraftIdAndWorkspaceIdAndClerkUserId(bailDraftId, wsId, userId)).thenReturn(Optional.of(bailDraft));

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        when(client.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("""
                        <<<BLOCK:apprehension_of_arrest_and_fir_facts>>>
                        1. Per Annexure P-1, FIR was lodged on false allegations.
                        <<<END_BLOCK>>>
                        <<<BLOCK:grounds_for_anticipatory_bail>>>
                        2. Applicant undertakes full cooperation.
                        <<<END_BLOCK>>>
                        <<<BLOCK:interim_protection_prayer>>>
                        3. Kindly grant pre-arrest bail.
                        <<<END_BLOCK>>>
                        """)
                .thenReturn("""
                        <<<BLOCK:preliminary_objections>>>
                        1. Per Annexure R-1, the complaint is not maintainable.
                        <<<END_BLOCK>>>
                        <<<BLOCK:parawise_reply>>>
                        2. Allegations denied.
                        <<<END_BLOCK>>>
                        <<<BLOCK:defense_and_counter_narrative>>>
                        3. No deficiency occurred.
                        <<<END_BLOCK>>>
                        <<<BLOCK:prayer_dismissal>>>
                        4. Dismiss complaint.
                        <<<END_BLOCK>>>
                        """);

        WorkspaceDraft bailDone = draftService.populateAiNarrativeBlocksAsync(wsId, bailDraftId, userId, "Draft bail");
        DocumentBlock firstBlock = bailDone.getDocumentBlocks().stream()
                .filter(b -> "apprehension_of_arrest_and_fir_facts".equals(b.aiBlockKey()))
                .findFirst().orElseThrow();
        assertTrue(firstBlock.provenanceRefs().stream().anyMatch(r -> doc.getDocumentId().equals(r.documentId())),
                "Annexure P-1 reference must map to document provenanceRefs");

        // B. Respondent pleading (written_statement_opposite_party) -> Annexure R-1
        WorkspaceDraft wsDraft = draftService.initializeDraft(wsId, userId, "written_statement_opposite_party", Map.of());
        UUID wsDraftId = UUID.randomUUID();
        wsDraft.setDraftId(wsDraftId);
        when(drRepo.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(wsDraftId, wsId, userId)).thenReturn(Optional.of(wsDraft));
        when(drRepo.findByDraftIdAndWorkspaceIdAndClerkUserId(wsDraftId, wsId, userId)).thenReturn(Optional.of(wsDraft));

        draftService.populateAiNarrativeBlocksAsync(wsId, wsDraftId, userId, "Draft written statement");
        verify(client.prompt().system(anyString()), atLeast(2)).user(promptCaptor.capture());
        List<String> captured = promptCaptor.getAllValues();
        assertTrue(captured.stream().anyMatch(s -> s.contains("Annexure P-1: FIR_Copy_2026.pdf")),
                "bnss_sec482_anticipatory_bail prompt must label vault files as Annexure P-1");
        assertTrue(captured.stream().anyMatch(s -> s.contains("Annexure R-1: FIR_Copy_2026.pdf")),
                "written_statement_opposite_party prompt must label vault files as Annexure R-1");
    }
}
