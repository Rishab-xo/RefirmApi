package com.app.refirm.workspace;

import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateParticular;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.triage.domain.ResolvedForum;
import com.app.refirm.workspace.controller.dto.CaseReadinessResponse;
import com.app.refirm.workspace.controller.dto.ContextNoteDTO;
import com.app.refirm.workspace.controller.dto.CreateContextNoteRequest;
import com.app.refirm.workspace.controller.dto.UpdateContextNoteRequest;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.ContextNoteCategory;
import com.app.refirm.workspace.domain.MatterEntryPath;
import com.app.refirm.workspace.domain.MatterOutputGoal;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceContextNote;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceFactProposalRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.CaseReadinessService;
import com.app.refirm.workspace.service.WorkspaceContextNoteService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkspaceContextNotesAndReadinessTest {

    @Mock
    private WorkspaceContextNoteRepository noteRepository;
    @Mock
    private LegalWorkspaceRepository workspaceRepository;
    @Mock
    private WorkspaceDocumentRepository documentRepository;
    @Mock
    private WorkspaceFactProposalRepository proposalRepository;
    @Mock
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;

    private WorkspaceContextNoteService noteService;
    private TemplateRegistryService registryService;
    private TemplateFactResolver factResolver;
    private CaseReadinessService readinessService;

    private final UUID wsId = UUID.randomUUID();
    private final String userId = "user_advocate_notes";

    @BeforeEach
    void setUp() {
        noteService = new WorkspaceContextNoteService(noteRepository, workspaceRepository);
        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();
        factResolver = new TemplateFactResolver();
        readinessService = new CaseReadinessService(
                workspaceRepository, documentRepository, proposalRepository,
                noteRepository, savedAuthorityRepository,
                new TemplateRecommendationService(registryService),
                registryService, factResolver
        );
    }

    @Test
    void contextNotesCrudAndIsolationFromAiExtraction() {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(noteRepository.save(any(WorkspaceContextNote.class))).thenAnswer(returnsFirstArg());

        ContextNoteDTO created = noteService.createNote(wsId, userId,
                new CreateContextNoteRequest(ContextNoteCategory.COURT_OBSERVATION, "Judge directed strict proof of service.", true));

        assertThat(created.category()).isEqualTo(ContextNoteCategory.COURT_OBSERVATION);
        assertThat(created.pinnedToDrafting()).isTrue();

        WorkspaceContextNote storedEntity = new WorkspaceContextNote();
        storedEntity.setNoteId(created.noteId());
        storedEntity.setWorkspaceId(wsId);
        storedEntity.setClerkUserId(userId);
        storedEntity.setCategory(created.category());
        storedEntity.setContent(created.content());
        storedEntity.setPinnedToDrafting(true);

        when(noteRepository.findByNoteIdAndWorkspaceIdAndClerkUserId(created.noteId(), wsId, userId))
                .thenReturn(Optional.of(storedEntity));

        ContextNoteDTO updated = noteService.updateNote(wsId, created.noteId(), userId,
                new UpdateContextNoteRequest(ContextNoteCategory.STRATEGY_REMINDER, "Emphasize limitation bar first.", false));

        assertThat(updated.category()).isEqualTo(ContextNoteCategory.STRATEGY_REMINDER);
        assertThat(updated.pinnedToDrafting()).isFalse();

        noteService.deleteNote(wsId, created.noteId(), userId);
        verify(noteRepository, times(1)).delete(storedEntity);
    }

    @Test
    void zeroDocReadinessAndExpandedTemplateFactResolverKeys() {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setPrimaryDomain(LegalDomain.CRIMINAL);
        ws.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        ws.setEntryPath(MatterEntryPath.MANUAL_METADATA);
        ws.setOutputGoal(MatterOutputGoal.FRESH_FILING);
        ws.setCourtName("Hon'ble High Court of Judicature at Bombay");
        ws.setCaseNumber("ABA/1042/2026");
        ws.setCnrNumber("MHHC01-009911-2026");
        ws.setFactLedger(CaseFactLedger.initial(
                new ExtractedFacts(
                        LegalDomain.CRIMINAL,
                        new PartyEntity("State of Maharashtra", EntityRole.OPPOSITE_PARTY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                        null,
                        List.of(new PartyEntity("Siddharth Kulkarni", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                        List.of(),
                        0.0,
                        List.of(),
                        List.of("FIR No. 210/2026"),
                        null,
                        "FIR No. 210/2026",
                        "PS Bandra",
                        null
                ),
                null
        ));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(wsId, userId)).thenReturn(List.of());

        CaseReadinessResponse readiness = readinessService.evaluateReadiness(wsId, userId, "bnss_sec482_anticipatory_bail");

        assertThat(readiness.documentsCount()).isZero();
        assertThat(readiness.recommendedTemplates()).isNotEmpty();
        assertThat(readiness.readinessScore()).isGreaterThan(35);
        assertThat(readiness.warnings()).anyMatch(w -> w.contains("0-doc readiness"));

        // Verify all new SUPPORTED_LEDGER_KEYS resolve cleanly
        TemplateManifest probeManifest = new TemplateManifest(
                "probe", "Probe", com.app.refirm.templates.domain.TemplateCategory.PLEADINGS_COMPLAINTS,
                LegalDomain.CRIMINAL, PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                "use", "note", "need", "basis",
                List.of(
                        new TemplateParticular("p_court", "Court", true, "courtName"),
                        new TemplateParticular("p_case", "Case", true, "caseNumber"),
                        new TemplateParticular("p_cnr", "CNR", false, "cnrNumber"),
                        new TemplateParticular("p_fir", "FIR", true, "firNumber"),
                        new TemplateParticular("p_ps", "Police Station", true, "policeStation")
                ),
                List.of(), "{{FACT:p_court}}"
        );
        Map<String, String> resolved = factResolver.resolveParticularsFromWorkspace(probeManifest, ws);
        assertThat(resolved)
                .containsEntry("p_court", "Hon'ble High Court of Judicature at Bombay")
                .containsEntry("p_case", "ABA/1042/2026")
                .containsEntry("p_cnr", "MHHC01-009911-2026")
                .containsEntry("p_fir", "FIR No. 210/2026")
                .containsEntry("p_ps", "PS Bandra");

        // Also check targetForum.forumName fallback when workspace.courtName and extractedFacts.courtForum are blank
        ws.setCourtName(null);
        ws.setLatestDraftingContext(new DraftingContext("", null, List.of(),
                new ResolvedForum("Sessions Court", "e-Filing", "Pune"),
                List.of(), null, false, null));
        Map<String, String> forumFallback = factResolver.resolveParticularsFromWorkspace(probeManifest, ws);
        assertThat(forumFallback).containsEntry("p_court", "Sessions Court");
    }

    @Test
    void accusedCriminalPartyGuardRejectsGovernmentBodyAndPreservesValidOrientations() {
        TemplateRegistryService registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();
        TemplateFactResolver factResolver = new TemplateFactResolver();
        TemplateManifest bail483 = registryService.getTemplateOrThrow("bnss_sec483_regular_bail");

        // 1. Gate A reversed ledger shape: OPPOSITE_PARTY_RESPONDENT + claimant=Arjun Mehta + oppositeParties=[State of Maharashtra (GOVERNMENT_BODY)]
        LegalWorkspace reversedWs = new LegalWorkspace();
        reversedWs.setWorkspaceId(UUID.randomUUID());
        reversedWs.setPrimaryDomain(LegalDomain.CRIMINAL);
        reversedWs.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        reversedWs.setCourtName("Sessions Court, Pune");
        reversedWs.setFactLedger(CaseFactLedger.initial(new ExtractedFacts(
                LegalDomain.CRIMINAL,
                new PartyEntity("Arjun Mehta", EntityRole.UNKNOWN, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                null,
                List.of(new PartyEntity("State of Maharashtra", EntityRole.GOVERNMENT_BODY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                List.of(),
                null
        ), null));

        TemplateFactResolver.ResolutionResult reversedResult = factResolver.resolveParticularsWithWarnings(bail483, reversedWs);
        assertThat(reversedResult.particulars())
                .doesNotContainKey("applicant_accused_name")
                .doesNotContainKey("respondent_state")
                .containsEntry("court_name", "Sessions Court, Pune");
        assertThat(reversedResult.warnings()).containsExactly(
                "Party roles look reversed: the workspace is set to represent the accused, but the ledger puts a government body (State of Maharashtra) on the accused side. Check the fact ledger's claimant and opposite parties."
        );

        // CaseReadinessService propagates the party warning + lists both slots as missing
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(reversedWs.getWorkspaceId(), userId))
                .thenReturn(Optional.of(reversedWs));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(reversedWs.getWorkspaceId(), userId))
                .thenReturn(List.of());

        CaseReadinessResponse readiness = readinessService.evaluateReadiness(
                reversedWs.getWorkspaceId(), userId, "bnss_sec483_regular_bail");
        assertThat(readiness.warnings()).anyMatch(w -> w.contains("Party roles look reversed") && w.contains("State of Maharashtra"));
        assertThat(readiness.missingParticulars())
                .extracting(CaseReadinessResponse.MissingParticularItem::key)
                .contains("applicant_accused_name", "respondent_state");

        // 2. Correctly oriented ledger (claimant=State of Maharashtra, oppositeParties=[Arjun Mehta]): resolves normally
        LegalWorkspace validWs = new LegalWorkspace();
        validWs.setWorkspaceId(UUID.randomUUID());
        validWs.setPrimaryDomain(LegalDomain.CRIMINAL);
        validWs.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        validWs.setFactLedger(CaseFactLedger.initial(new ExtractedFacts(
                LegalDomain.CRIMINAL,
                new PartyEntity("State of Maharashtra", EntityRole.GOVERNMENT_BODY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                null,
                List.of(new PartyEntity("Arjun Mehta", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                List.of(),
                null
        ), null));

        TemplateFactResolver.ResolutionResult validResult = factResolver.resolveParticularsWithWarnings(bail483, validWs);
        assertThat(validResult.warnings()).isEmpty();
        assertThat(validResult.particulars())
                .containsEntry("applicant_accused_name", "Arjun Mehta")
                .containsEntry("respondent_state", "State of Maharashtra");

        // 3. Non-criminal template with OPPOSITE_PARTY_RESPONDENT + GOVERNMENT_BODY client is unaffected
        TemplateManifest nonCriminalManifest = new TemplateManifest(
                "civil_govt_defense", "Civil Reply", com.app.refirm.templates.domain.TemplateCategory.REPLIES_DEFENSE,
                LegalDomain.CIVIL_PROPERTY, PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                "use", "note", "need", "basis",
                List.of(
                        new TemplateParticular("defendant_name", "Defendant", true, "perspectiveClient.name"),
                        new TemplateParticular("plaintiff_name", "Plaintiff", true, "perspectiveOpposite.name")
                ),
                List.of(), "{{FACT:defendant_name}}"
        );
        TemplateFactResolver.ResolutionResult civilResult = factResolver.resolveParticularsWithWarnings(nonCriminalManifest, reversedWs);
        assertThat(civilResult.warnings()).isEmpty();
        assertThat(civilResult.particulars())
                .containsEntry("defendant_name", "State of Maharashtra")
                .containsEntry("plaintiff_name", "Arjun Mehta");
    }

    @Test
    @DisplayName("Gate A Polish: TemplateFactResolver honors MANUAL courtName/clientName, extracts Prosecuting State, and blocks Civil fallback on Criminal")
    void gateATemplateFactResolverPrecedenceAndCriminalForumSafety() {
        TemplateManifest bail482 = registryService.getTemplateOrThrow("bnss_sec482_anticipatory_bail");

        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(UUID.randomUUID());
        ws.setPrimaryDomain(LegalDomain.CRIMINAL);
        ws.setPartyPerspective(PartyPerspective.OPPOSITE_PARTY_RESPONDENT);
        ws.setCourtName("High Court of Punjab and Haryana");
        ws.setClientName("Fakeer Muhammad");
        ws.setFactLedger(CaseFactLedger.initial(new ExtractedFacts(
                LegalDomain.CRIMINAL,
                new PartyEntity("State of Punjab", EntityRole.GOVERNMENT_BODY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                null,
                List.of(new PartyEntity("Fakeer Muhammad", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                List.of(),
                0.0,
                List.of(),
                List.of("131 dated 12.12.2024"),
                "Appropriate Civil Court",
                "131 dated 12.12.2024",
                "Sadar Ahmedgarh, District Malerkotla, Punjab",
                null
        ), null));

        TemplateFactResolver.ResolutionResult res = factResolver.resolveParticularsWithWarnings(bail482, ws);
        assertThat(res.warnings()).isEmpty();
        assertThat(res.particulars())
                .containsEntry("court_name", "High Court of Punjab and Haryana")
                .containsEntry("applicant_name", "Fakeer Muhammad")
                .containsEntry("respondent_state", "State of Punjab");

        // When MANUAL courtName is absent, Criminal template must reject "Appropriate Civil Court" fallback
        ws.setCourtName(null);
        TemplateFactResolver.ResolutionResult noCourtRes = factResolver.resolveParticularsWithWarnings(bail482, ws);
        assertThat(noCourtRes.particulars().get("court_name")).isNull();
    }
}
