package com.app.refirm.workspace;

import com.app.refirm.dashboard.dto.MatterDashboardDTOs;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.service.AuthorityDrawerService;
import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.workspace.controller.dto.FactProposalResolutionResponse;
import com.app.refirm.workspace.controller.dto.ResolveFactProposalRequest;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.DocumentExtractedSnapshot;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.domain.ProposalType;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceFactProposal;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceFactProposalRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.FactReconcilerService.FactSourceContext;
import com.app.refirm.workspace.service.WorkspaceFactProposalService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkspaceFactProposalServiceTest {

    @Mock
    private WorkspaceFactProposalRepository proposalRepository;

    @Mock
    private LegalWorkspaceRepository workspaceRepository;

    @Mock
    private WorkspaceDocumentRepository documentRepository;

    @Mock
    private WorkspaceDraftRepository draftRepository;

    @Mock
    private WorkspaceArgumentSheetRepository argumentSheetRepository;

    @Mock
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;

    @Mock
    private AuthorityDrawerService drawerService;

    private FactReconcilerService reconcilerService;
    private ObjectMapper objectMapper;
    private WorkspaceFactProposalService proposalService;

    private final UUID wsId = UUID.randomUUID();
    private final String userId = "user_advocate_1";

    @BeforeEach
    void setUp() {
        reconcilerService = new FactReconcilerService();
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        proposalService = new WorkspaceFactProposalService(reconcilerService, proposalRepository, workspaceRepository, objectMapper);
        lenient().when(workspaceRepository.save(any(LegalWorkspace.class))).thenAnswer(returnsFirstArg());
        lenient().when(proposalRepository.save(any(WorkspaceFactProposal.class))).thenAnswer(returnsFirstArg());
    }

    @Test
    void deduplicatesIdenticalPendingProposalsAndResolvesAcceptMergeIgnore() {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setFactLedger(new CaseFactLedger(
                1,
                new ExtractedFacts(
                        LegalDomain.BANKING,
                        new PartyEntity("Kavita Rao", EntityRole.CONSUMER, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                        null,
                        List.of(new PartyEntity("Axis Bank", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                        List.of(),
                        50000.0
                ),
                new ExtractedFactsDTO(com.app.refirm.rules.model.LegalDomain.BANKING, 50000L, "Pune", "Axis Bank", null),
                Set.of(),
                Instant.now()
        ));

        List<WorkspaceFactProposal> savedProposals = new ArrayList<>();
        when(proposalRepository.existsByWorkspaceIdAndFieldKeyAndNormalizedFingerprintAndStatus(eq(wsId), any(), any(), eq(ProposalStatus.PENDING)))
                .thenAnswer(inv -> savedProposals.stream().anyMatch(p ->
                        p.getFieldKey().equals(inv.getArgument(1))
                                && p.getNormalizedFingerprint().equals(inv.getArgument(2))
                                && p.getStatus() == ProposalStatus.PENDING));
        when(proposalRepository.save(any(WorkspaceFactProposal.class))).thenAnswer(inv -> {
            WorkspaceFactProposal p = inv.getArgument(0);
            if (savedProposals.stream().noneMatch(e -> e.getProposalId().equals(p.getProposalId()))) {
                savedProposals.add(p);
            }
            return p;
        });

        UUID docId = UUID.randomUUID();
        ExtractedFacts conflicting = new ExtractedFacts(
                LegalDomain.BANKING,
                null,
                null,
                List.of(new PartyEntity("HDFC Bank", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                List.of(),
                125000.0
        );
        ExtractedFactsDTO conflictingRule = new ExtractedFactsDTO(null, 125000L, "Mumbai", null, null);

        // Call twice with identical conflicts -> only 3 proposals stored, no duplicates
        FactSourceContext ctx = new FactSourceContext(docId, "statement.pdf", Map.of("estimatedFinancialLoss", 3), Map.of());
        proposalService.reconcileAndPersist(ws, conflicting, conflictingRule, ctx);
        proposalService.reconcileAndPersist(ws, conflicting, conflictingRule, ctx);

        assertThat(savedProposals).hasSize(3);
        WorkspaceFactProposal lossProp = savedProposals.stream()
                .filter(p -> p.getFieldKey().equals("estimatedFinancialLoss"))
                .findFirst().orElseThrow();
        WorkspaceFactProposal oppProp = savedProposals.stream()
                .filter(p -> p.getFieldKey().equals("oppositeParties"))
                .findFirst().orElseThrow();
        WorkspaceFactProposal locProp = savedProposals.stream()
                .filter(p -> p.getFieldKey().equals("location"))
                .findFirst().orElseThrow();

        when(workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenReturn(Optional.of(ws));
        when(proposalRepository.findByProposalIdAndWorkspaceIdAndClerkUserId(lossProp.getProposalId(), wsId, userId))
                .thenReturn(Optional.of(lossProp));
        when(proposalRepository.findByProposalIdAndWorkspaceIdAndClerkUserId(oppProp.getProposalId(), wsId, userId))
                .thenReturn(Optional.of(oppProp));
        when(proposalRepository.findByProposalIdAndWorkspaceIdAndClerkUserId(locProp.getProposalId(), wsId, userId))
                .thenReturn(Optional.of(locProp));

        // 1. ACCEPT estimatedFinancialLoss with lockField=true
        FactProposalResolutionResponse acceptRes = proposalService.resolveProposal(
                wsId, lossProp.getProposalId(), userId, new ResolveFactProposalRequest("ACCEPT", true));

        assertThat(acceptRes.proposal().status()).isEqualTo(ProposalStatus.ACCEPTED);
        assertThat(acceptRes.factLedger().version()).isEqualTo(2);
        assertThat(acceptRes.factLedger().extractedFacts().estimatedFinancialLoss()).isEqualTo(125000.0);
        assertThat(acceptRes.factLedger().ruleEvaluationFacts().disputeAmount()).isEqualTo(125000L);
        assertThat(acceptRes.factLedger().isLocked("estimatedFinancialLoss")).isTrue();
        assertThat(acceptRes.factLedger().isLocked("disputeAmount")).isTrue();
        assertThat(acceptRes.factLedger().provenanceFor("estimatedFinancialLoss").pageNumber()).isEqualTo(3);

        // 2. MERGE new oppositeParty without replacing existing Axis Bank
        FactProposalResolutionResponse mergeRes = proposalService.resolveProposal(
                wsId, oppProp.getProposalId(), userId, new ResolveFactProposalRequest("MERGE", false));

        assertThat(mergeRes.proposal().status()).isEqualTo(ProposalStatus.MERGED);
        assertThat(mergeRes.factLedger().version()).isEqualTo(3);
        assertThat(mergeRes.factLedger().extractedFacts().oppositeParties())
                .extracting(PartyEntity::name)
                .containsExactly("Axis Bank", "HDFC Bank");

        // 3. IGNORE conflicting location -> status becomes IGNORED, ledger version stays 3, "Pune" untouched
        FactProposalResolutionResponse ignoreRes = proposalService.resolveProposal(
                wsId, locProp.getProposalId(), userId, new ResolveFactProposalRequest("IGNORE", false));

        assertThat(ignoreRes.proposal().status()).isEqualTo(ProposalStatus.IGNORED);
        assertThat(ignoreRes.factLedger().version()).isEqualTo(3);
        assertThat(ignoreRes.factLedger().ruleEvaluationFacts().location()).isEqualTo("Pune");
    }

    @Test
    void attachChatToMatterCreatesProposalInsteadOfSilentOverwriteAndCacheHitSkipsRawKeyEntities() {
        LegalWorkspace targetMatter = new LegalWorkspace();
        targetMatter.setWorkspaceId(wsId);
        targetMatter.setClerkUserId(userId);
        targetMatter.setTitle("Primary Case");
        targetMatter.setFactLedger(new CaseFactLedger(
                1,
                new ExtractedFacts(LegalDomain.CONSUMER, new PartyEntity("Target Client", null, null, null), null, List.of(), List.of(), 40000.0),
                null, Set.of(), Instant.now()
        ));

        UUID sourceConsultId = UUID.randomUUID();
        LegalWorkspace sourceConsult = new LegalWorkspace();
        sourceConsult.setWorkspaceId(sourceConsultId);
        sourceConsult.setClerkUserId(userId);
        sourceConsult.setTitle("Intake Consult");
        sourceConsult.setFactLedger(new CaseFactLedger(
                1,
                new ExtractedFacts(LegalDomain.CONSUMER, new PartyEntity("Different Claimant", null, null, null), null, List.of(), List.of(), 90000.0),
                null, Set.of(), Instant.now()
        ));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(wsId, userId)).thenReturn(Optional.of(targetMatter));
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(targetMatter));
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(sourceConsultId, userId)).thenReturn(Optional.of(sourceConsult));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(any(), eq(userId))).thenReturn(List.of());
        when(draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(), eq(userId))).thenReturn(List.of());
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(), eq(userId))).thenReturn(List.of());
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(any(), eq(userId))).thenReturn(List.of());
        when(drawerService.getRelevantAuthoritiesForDomain(any(), eq(wsId), eq(userId))).thenReturn(List.of());

        List<WorkspaceFactProposal> created = new ArrayList<>();
        when(proposalRepository.save(any(WorkspaceFactProposal.class))).thenAnswer(inv -> {
            WorkspaceFactProposal p = inv.getArgument(0);
            created.add(p);
            return p;
        });

        MatterDashboardService dashboardService = new MatterDashboardService(
                workspaceRepository, documentRepository, draftRepository, argumentSheetRepository,
                savedAuthorityRepository, null, reconcilerService, drawerService,
                null, null, proposalService, proposalRepository, null
        );

        MatterDashboardDTOs.MatterDashboardResponse resp = dashboardService.attachChatToMatter(wsId, sourceConsultId, userId);

        assertThat(resp.factLedger().extractedFacts().claimant().name()).isEqualTo("Target Client");
        assertThat(resp.factLedger().extractedFacts().estimatedFinancialLoss()).isEqualTo(40000.0);
        assertThat(created).extracting(WorkspaceFactProposal::getFieldKey, WorkspaceFactProposal::getProposalType)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("claimant", ProposalType.CONFLICT_SCALAR),
                        org.assertj.core.groups.Tuple.tuple("estimatedFinancialLoss", ProposalType.CONFLICT_SCALAR)
                );

        // Also prove SHA-256 cache-hit never turns raw okfManifest.keyEntities ("Hon'ble High Court") into oppositeParties
        WorkspaceDocument cachedDoc = new WorkspaceDocument();
        cachedDoc.setDocumentId(UUID.randomUUID());
        cachedDoc.setWorkspaceId(UUID.randomUUID());
        cachedDoc.setClerkUserId(userId);
        cachedDoc.setFileName("cached.pdf");
        cachedDoc.setDocumentType(DocumentType.EVIDENCE_OTHER);
        cachedDoc.setIngestionStatus(IngestionStatus.READY);
        cachedDoc.setOkfManifest(new DocumentOkfManifest("Gist", List.of("Hon'ble High Court", "RBI"), List.of(), List.of(), Map.of("general", List.of(1))));
        cachedDoc.setExtractedFactsSnapshot(new DocumentExtractedSnapshot(null, null));

        when(documentRepository.findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(eq(userId), any(), any()))
                .thenReturn(Optional.of(cachedDoc));
        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(returnsFirstArg());

        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                workspaceRepository, documentRepository, null, reconcilerService, null,
                mock(com.app.refirm.workspace.ingestion.DocumentPageExtractor.class),
                new com.app.refirm.workspace.ingestion.OcrQualityGate(),
                mock(com.app.refirm.workspace.ingestion.DocumentOkfIndexer.class),
                savedAuthorityRepository, draftRepository, argumentSheetRepository,
                null, null, null, proposalService, proposalRepository, null
        );

        orchestrator.ingestDocument(wsId, userId, "cached.pdf", DocumentType.EVIDENCE_OTHER, "hello".getBytes(StandardCharsets.UTF_8));
        assertThat(targetMatter.getFactLedger().extractedFacts().oppositeParties()).isEmpty();
    }
}
