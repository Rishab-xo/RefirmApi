package com.app.refirm.dashboard;

import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.dashboard.dto.MatterDashboardDTOs.MatterDashboardResponse;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.dto.InspectorDTOs.JudgmentAuthorityCard;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.AuthorityDrawerService;
import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.MatterMetadataSource;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceFactProposalRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.WorkspaceFactProposalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MatterDashboardHydrationTest {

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
    @Mock
    private PrecedentIndexRepository precedentIndexRepository;
    @Mock
    private WorkspaceFactProposalRepository proposalRepository;
    @Mock
    private WorkspaceContextNoteRepository contextNoteRepository;

    private MatterDashboardService dashboardService;
    private final UUID wsId = UUID.randomUUID();
    private final String userId = "user_advocate_dash";

    @BeforeEach
    void setUp() {
        dashboardService = new MatterDashboardService(
                workspaceRepository, documentRepository, draftRepository, argumentSheetRepository,
                savedAuthorityRepository, null, new FactReconcilerService(), drawerService,
                precedentIndexRepository, null, null, proposalRepository, contextNoteRepository
        );
    }

    @Test
    void emptyMetadataReturnsEmptyCourtCasesAndBatchHydratesSavedAuthoritiesWithoutAbstainedOrMockDates() {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setTitle("Cheque Dishonour Matter");
        ws.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.BANKING);

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(wsId, userId)).thenReturn(List.of());
        when(draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, userId)).thenReturn(List.of());

        WorkspaceSavedAuthority knownAuth = new WorkspaceSavedAuthority(wsId, userId, "sc-dashrath-2014", "Dashrath Rupsingh", "(2014) 9 SCC 129");
        WorkspaceSavedAuthority unknownAuth = new WorkspaceSavedAuthority(wsId, userId, "custom-hc-001", "Custom HC Precedent", "2025 HC 12");
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId))
                .thenReturn(List.of(knownAuth, unknownAuth));

        PrecedentIndexRecord dbRec = new PrecedentIndexRecord(
                "sc-dashrath-2014", "dedup", "", "", "IRAC_ENRICHED",
                "Dashrath Rupsingh Rathod v. State of Maharashtra",
                "SC", "Supreme Court of India", 15, "2014-08-01", 2014, "(2014) 9 SCC 129",
                List.of("AIR 2014 SC 3519"), LegalDomain.BANKING, List.of(), List.of("NI Act S.138"),
                List.of(), List.of(), "BOTH_SIDES", "ALLOWED",
                "Territorial jurisdiction lies where cheque is dishonoured.",
                List.of("Place of dishonour governs S.138 jurisdiction."), List.of(),
                new IracBrief("facts", List.of(), List.of(), "Full ratio", "Allowed"),
                true, "", "", "sc-v1.0", 420, 3, 18, "ABSTAINED", null
        );
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(dbRec));

        JudgmentAuthorityCard relWithForbiddenStatus = new JudgmentAuthorityCard(
                "rel-1", "Relevant Case", "Delhi High Court", "2021-01-10", "2021 DHC 1",
                List.of(), "VERIFIED_CORPUS", null, "snippet", 1, "summary", List.of(),
                false, 10, List.of(), 2021, "FOLLOWED", null, null
        );
        when(drawerService.getRelevantAuthoritiesForDomain("BANKING", wsId, userId))
                .thenReturn(List.of(relWithForbiddenStatus));

        MatterDashboardResponse response = dashboardService.getDashboard(wsId, userId);

        assertThat(response.courtCasesTracked()).isEmpty();
        verify(precedentIndexRepository, times(1)).findByAuthorityIds(anyCollection());

        assertThat(response.authorities()).hasSize(3);
        JudgmentAuthorityCard hydrated = response.authorities().get(0);
        assertThat(hydrated.authorityId()).isEqualTo("sc-dashrath-2014");
        assertThat(hydrated.judgmentDate()).isEqualTo("2014-08-01");
        assertThat(hydrated.decisionYear()).isEqualTo(2014);
        assertThat(hydrated.summary()).isEqualTo("Territorial jurisdiction lies where cheque is dishonoured.");
        assertThat(hydrated.goodLawStatus()).isEqualTo("GOOD_LAW");

        JudgmentAuthorityCard fallback = response.authorities().get(1);
        assertThat(fallback.caseTitle()).isEqualTo("Custom HC Precedent");
        assertThat(fallback.judgmentDate()).isNull();

        JudgmentAuthorityCard relevantCard = response.authorities().get(2);
        assertThat(relevantCard.goodLawStatus()).isEqualTo("GOOD_LAW");

        // Ensure zero hardcoded mock dates or mock CNR exist anywhere
        assertThat(response.authorities()).noneMatch(a -> "2022-08-08".equals(a.judgmentDate()));
        assertThat(response.courtCasesTracked()).noneMatch(c -> "DLCT01-002934-2026".equals(c.cnrNumber()));
    }

    @Test
    void realMetadataAppearsOnDashboardAndManualMetadataIsNeverOverwrittenByPdfExtraction() {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setCourtName("Hon'ble High Court of Delhi");
        ws.setCaseNumber("W.P.(C) 1042/2026");
        ws.setNextHearingDate(LocalDate.of(2026, 12, 18));
        ws.setLitigationStage("Notice Issued");
        ws.setMetadataSource(MatterMetadataSource.MANUAL);

        when(workspaceRepository.save(any(LegalWorkspace.class))).thenAnswer(returnsFirstArg());
        WorkspaceFactProposalService proposalService = new WorkspaceFactProposalService(
                new FactReconcilerService(), proposalRepository, workspaceRepository, new ObjectMapper()
        );

        ExtractedFacts pdfExtracted = new ExtractedFacts(
                com.app.refirm.triage.domain.LegalDomain.CONSTITUTIONAL,
                null, null, List.of(), List.of(), 0.0,
                List.of(), List.of("W.P.(C) 9999/2025"),
                "District Court Saket", null, null, "DLST01-999999-2025"
        );
        proposalService.reconcileAndPersist(ws, pdfExtracted, null, FactReconcilerService.FactSourceContext.empty());

        // MANUAL metadata preserved against PDF overwrite
        assertThat(ws.getCourtName()).isEqualTo("Hon'ble High Court of Delhi");
        assertThat(ws.getCaseNumber()).isEqualTo("W.P.(C) 1042/2026");
        assertThat(ws.getCnrNumber()).isNull();
        assertThat(ws.getMetadataSource()).isEqualTo(MatterMetadataSource.MANUAL);

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(wsId, userId)).thenReturn(Optional.of(ws));
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(wsId, userId)).thenReturn(List.of());
        when(draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId)).thenReturn(List.of());
        when(drawerService.getRelevantAuthoritiesForDomain(any(), eq(wsId), eq(userId))).thenReturn(List.of());

        MatterDashboardResponse resp = dashboardService.getDashboard(wsId, userId);
        assertThat(resp.courtCasesTracked()).hasSize(1);
        assertThat(resp.courtCasesTracked().get(0).courtName()).isEqualTo("Hon'ble High Court of Delhi");
        assertThat(resp.courtCasesTracked().get(0).caseNumber()).isEqualTo("W.P.(C) 1042/2026");
        assertThat(resp.courtCasesTracked().get(0).nextHearingDate()).isEqualTo("2026-12-18");
    }
}
