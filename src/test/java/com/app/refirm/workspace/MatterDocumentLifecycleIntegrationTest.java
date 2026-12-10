package com.app.refirm.workspace;

import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.arguments.service.ArgumentMarkdownRenderer;
import com.app.refirm.arguments.service.ArgumentPrepService;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.WorkspaceUploadedPrecedentProvider;
import com.app.refirm.dashboard.dto.MatterDashboardDTOs;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.dto.InspectorDTOs.JudgmentAuthorityCard;
import com.app.refirm.inspector.service.AuthorityDrawerService;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDetailResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.domain.StructuredDocumentSummary;
import com.app.refirm.workspace.domain.WorkspaceMode;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.CaseDocumentOkfRetriever;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceAssistantService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspacePromptRouterService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MatterDocumentLifecycleIntegrationTest {

    private static final String USER_A = "user_clerk_A";
    private static final String USER_B = "user_clerk_B";
    private static final String BUCKET = "refirmai-user-docs-test";

    private UUID matterId;
    private LegalWorkspace matterWorkspace;
    private Map<UUID, WorkspaceDocument> docStore;
    private Map<UUID, List<WorkspaceDocumentPage>> pageStore;

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceDocumentPageRepository pageRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceArgumentSheetRepository argumentSheetRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private WorkspaceStoragePort storagePort;

    private UserDocumentStorageService userDocumentStorageService;
    private WorkspaceOrchestratorService orchestratorService;
    private AuthorityDrawerService authorityDrawerService;
    private MatterDashboardService matterDashboardService;
    private CaseDocumentOkfRetriever okfRetriever;
    private WorkspaceUploadedPrecedentProvider uploadedPrecedentProvider;
    private ArgumentPrepService argumentPrepService;
    private ChatClient chatClient;

    @BeforeEach
    void setUp() {
        matterId = UUID.randomUUID();
        matterWorkspace = new LegalWorkspace();
        matterWorkspace.setWorkspaceId(matterId);
        matterWorkspace.setClerkUserId(USER_A);
        matterWorkspace.setMode(WorkspaceMode.CASE_PROJECT);
        matterWorkspace.setTitle("Sharma vs ABC Ltd");
        matterWorkspace.setPrimaryDomain(LegalDomain.CONSUMER);
        matterWorkspace.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        matterWorkspace.setFactLedger(new CaseFactLedger(1, null, null, Collections.emptySet(), Instant.now()));

        docStore = new ConcurrentHashMap<>();
        pageStore = new ConcurrentHashMap<>();

        workspaceRepository = mock(LegalWorkspaceRepository.class);
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(matterId, USER_A))
                .thenReturn(Optional.of(matterWorkspace));
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(matterId, USER_B))
                .thenReturn(Optional.empty());

        documentRepository = mock(WorkspaceDocumentRepository.class);
        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            docStore.put(d.getDocumentId(), d);
            return d;
        });
        when(documentRepository.findById(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(docStore.get(inv.getArgument(0))));
        when(documentRepository.findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String user = inv.getArgument(1);
                    WorkspaceDocument d = docStore.get(id);
                    return (d != null && user.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            ? Optional.of(d)
                            : Optional.empty();
                });
        when(documentRepository.findByDocumentIdAndWorkspaceIdAndClerkUserIdAndDeletedAtIsNull(
                any(UUID.class), any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    UUID ws = inv.getArgument(1);
                    String user = inv.getArgument(2);
                    WorkspaceDocument d = docStore.get(id);
                    return (d != null && ws.equals(d.getWorkspaceId()) && user.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            ? Optional.of(d)
                            : Optional.empty();
                });
        when(documentRepository.findByClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(anyString()))
                .thenAnswer(inv -> {
                    String user = inv.getArgument(0);
                    return docStore.values().stream()
                            .filter(d -> user.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt).reversed())
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String user = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && user.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String user = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && user.equals(d.getClerkUserId())
                                    && d.getDeletedAt() == null && d.getIngestionStatus() != IngestionStatus.DELETED)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
                any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String user = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && user.equals(d.getClerkUserId())
                                    && d.isIncludedInCaseContext() && d.getDeletedAt() == null
                                    && d.getIngestionStatus() != IngestionStatus.DELETED)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.countByStorageObjectKeyAndDeletedAtIsNull(anyString()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    return docStore.values().stream()
                            .filter(d -> key.equals(d.getStorageObjectKey()) && d.getDeletedAt() == null)
                            .count();
                });
        when(documentRepository.lockActiveDocumentsByStorageObjectKey(anyString())).thenReturn(List.of());

        pageRepository = mock(WorkspaceDocumentPageRepository.class);
        when(pageRepository.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(any(UUID.class), anyCollection()))
                .thenAnswer(inv -> pageStore.getOrDefault(inv.getArgument(0), List.of()));
        when(pageRepository.findByDocumentIdOrderByPageNumberAsc(any(UUID.class)))
                .thenAnswer(inv -> pageStore.getOrDefault(inv.getArgument(0), List.of()));

        draftRepository = mock(WorkspaceDraftRepository.class);
        when(draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(), anyString())).thenReturn(List.of());

        argumentSheetRepository = mock(WorkspaceArgumentSheetRepository.class);
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(), anyString())).thenReturn(List.of());
        when(argumentSheetRepository.save(any(WorkspaceArgumentSheet.class))).thenAnswer(inv -> inv.getArgument(0));

        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(any(), anyString())).thenReturn(List.of());

        storagePort = mock(WorkspaceStoragePort.class);
        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.bucketName()).thenReturn(BUCKET);
        when(storagePort.generatePresignedPutUrl(anyString(), anyString(), anyLong(), any(Duration.class)))
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedUpload("https://s3.example/" + inv.getArgument(0), Map.of(), 900L));
        when(storagePort.exists(anyString())).thenReturn(true);
        when(storagePort.headObject(anyString())).thenReturn(new WorkspaceStoragePort.StoredObjectHead(
                1024L,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        ));

        userDocumentStorageService = new UserDocumentStorageService(
                workspaceRepository, documentRepository, storagePort, null, null, 900L, 78_643_200L
        );
        orchestratorService = new WorkspaceOrchestratorService(
                workspaceRepository, documentRepository, pageRepository,
                new FactReconcilerService(), mock(TriagePipelineOrchestrator.class),
                null, null, null, savedAuthorityRepository, draftRepository, argumentSheetRepository, null
        );
        uploadedPrecedentProvider = new WorkspaceUploadedPrecedentProvider(documentRepository);
        authorityDrawerService = new AuthorityDrawerService(
                workspaceRepository, documentRepository, savedAuthorityRepository,
                uploadedPrecedentProvider, null, pageRepository, null, null, null, null
        );
        matterDashboardService = new MatterDashboardService(
                workspaceRepository, documentRepository, draftRepository, argumentSheetRepository,
                savedAuthorityRepository, orchestratorService, new FactReconcilerService(), authorityDrawerService
        );
        okfRetriever = new CaseDocumentOkfRetriever(documentRepository, pageRepository);

        chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("{\"pitch\":\"Courtroom submission\",\"submissions\":[]}");

        argumentPrepService = new ArgumentPrepService(
                workspaceRepository, documentRepository, argumentSheetRepository,
                uploadedPrecedentProvider, new AuthorityFirewallSanitizer(),
                new ArgumentMarkdownRenderer(), chatClient, new ObjectMapper()
        );
    }

    @Test
    @DisplayName("Full Matter lifecycle: initiate -> confirm -> delete excludes deleted document across Dashboard, Listing, OKF, Arguments, Precedents, and Authority Drawer while preserving independent docs")
    void fullMatterLifecycleExcludesDeletedAcrossAllConsumers() {
        // 1. Initiate & confirm 3 Matter documents + 1 independent document via real UserDocumentStorageService
        UUID docA = initiateAndConfirmMatterDoc("Contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                DocumentType.CONTRACT_AGREEMENT, matterId, Instant.parse("2026-12-01T10:00:00Z"));
        UUID docB = initiateAndConfirmMatterDoc("OldEvidence.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                DocumentType.JUDGMENT_PRECEDENT, matterId, Instant.parse("2026-12-01T10:01:00Z"));
        UUID docC = initiateAndConfirmMatterDoc("Notice.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                DocumentType.JUDGMENT_PRECEDENT, matterId, Instant.parse("2026-12-01T10:02:00Z"));
        UUID independentDoc = initiateAndConfirmMatterDoc("PersonalNotes.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                DocumentType.EVIDENCE_OTHER, null, Instant.parse("2026-12-01T10:03:00Z"));

        // Enrich Matter docs with realistic OKF/pages/precedent summaries to simulate active processed Matter context
        enrichDocForRetrieval(docA, "Contract_Lease.pdf", DocumentType.CONTRACT_AGREEMENT, "termination_clause",
                "Sharma consumer lease contract Clause 14 termination notice period of 30 days.");
        enrichDocForRetrieval(docB, "Deleted_Precedent.pdf", DocumentType.JUDGMENT_PRECEDENT, "deleted_issue",
                "Sharma consumer old precedent ratio that must disappear after deletion.");
        enrichDocForRetrieval(docC, "Active_Precedent.pdf", DocumentType.JUDGMENT_PRECEDENT, "active_issue",
                "Sharma consumer active binding Supreme Court precedent ratio.");

        // Before delete: Matter dashboard shows 3 files
        MatterDashboardDTOs.MatterDashboardResponse beforeDash = matterDashboardService.getDashboard(matterId, USER_A);
        assertThat(beforeDash.statsSubtitle().filesCount()).isEqualTo(3);
        assertThat(beforeDash.files()).extracting(WorkspaceDocumentDTO::documentId)
                .containsExactly(docA, docB, docC);

        // Delete Document B through the real service lifecycle
        userDocumentStorageService.deleteDocument(USER_A, docB);

        // 2. Matter Dashboard excludes B and shows count = 2
        MatterDashboardDTOs.MatterDashboardResponse afterDash = matterDashboardService.getDashboard(matterId, USER_A);
        assertThat(afterDash.statsSubtitle().filesCount()).isEqualTo(2);
        assertThat(afterDash.files()).extracting(WorkspaceDocumentDTO::documentId)
                .containsExactly(docA, docC);

        // 3. Workspace listing, detail, and summary exclude B
        List<WorkspaceDocumentDTO> wsDocs = orchestratorService.listWorkspaceDocuments(matterId, USER_A);
        assertThat(wsDocs).extracting(WorkspaceDocumentDTO::documentId).containsExactly(docA, docC);

        WorkspaceDetailResponse detail = orchestratorService.getWorkspaceDetail(matterId, USER_A);
        assertThat(detail.documents()).extracting(d -> d.documentId()).containsExactly(docA, docC);

        assertThat(orchestratorService.getDocumentSummary(matterId, docA, USER_A).fileName()).isEqualTo("Contract_Lease.pdf");
        ResponseStatusException deletedSummaryEx = assertThrows(ResponseStatusException.class,
                () -> orchestratorService.getDocumentSummary(matterId, docB, USER_A));
        assertThat(deletedSummaryEx.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // 4. OKF Retrieval returns pages from A/C only and never B
        List<WorkspaceDocumentPage> okfPages = okfRetriever.retrievePinnedPages(matterId, USER_A, "deleted_issue termination_clause active_issue");
        assertThat(okfPages).extracting(WorkspaceDocumentPage::getDocumentId)
                .contains(docA, docC)
                .doesNotContain(docB);

        // 5. Uploaded Precedent Provider & Authority Drawer exclude B and keep C
        List<VerifiedPrecedentAuthority> precedents = uploadedPrecedentProvider.resolveVerifiedPrecedents(matterWorkspace);
        assertThat(precedents).extracting(VerifiedPrecedentAuthority::authorityId)
                .containsExactly(docC.toString())
                .doesNotContain(docB.toString());

        List<JudgmentAuthorityCard> drawerCards = authorityDrawerService.getRelevantAuthoritiesForDomain("CONSUMER", matterId, USER_A);
        assertThat(drawerCards).extracting(JudgmentAuthorityCard::authorityId)
                .contains(docC.toString())
                .doesNotContain(docB.toString());

        // 6. ArgumentPrepService prompt/context excludes B (Contract_Lease.pdf present, Deleted_Precedent.pdf absent)
        argumentPrepService.generateArgumentSheet(matterId, USER_A, PartyPerspective.CLAIMANT_PETITIONER, "termination clause");
        var userPromptCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(chatClient.prompt().system(anyString()), atLeastOnce()).user(userPromptCaptor.capture());
        String allPromptsSent = String.join("\n", userPromptCaptor.getAllValues());
        assertThat(allPromptsSent).contains("Contract_Lease.pdf");
        assertThat(allPromptsSent).contains("Active_Precedent.pdf");
        assertThat(allPromptsSent).doesNotContain("Deleted_Precedent.pdf");

        // 6b. WorkspaceAssistantService excludes B from prompt & citations
        ChatClient assistantChat = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        when(assistantChat.prompt().user(anyString()).call().content()).thenReturn("Grounded answer.");
        WorkspaceAssistantService assistantService = new WorkspaceAssistantService(
                workspaceRepository, documentRepository, okfRetriever, assistantChat
        );
        var assistantResponse = assistantService.askWorkspaceAssistant(matterId, USER_A, "termination_clause");
        assertThat(assistantResponse.citations()).extracting(c -> c.documentId())
                .contains(docA)
                .doesNotContain(docB);
        var assistantPromptCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(assistantChat.prompt(), atLeastOnce()).user(assistantPromptCaptor.capture());
        String assistantPrompts = String.join("\n", assistantPromptCaptor.getAllValues());
        assertThat(assistantPrompts).contains("Contract_Lease.pdf");
        assertThat(assistantPrompts).doesNotContain("Deleted_Precedent.pdf");

        // 7. Authorization: USER_B cannot access USER_A's Matter dashboard or documents
        assertThrows(IllegalArgumentException.class, () -> matterDashboardService.getDashboard(matterId, USER_B));
        assertThrows(IllegalArgumentException.class, () -> orchestratorService.listWorkspaceDocuments(matterId, USER_B));
        assertThat(userDocumentStorageService.listDocuments(USER_B, null)).isEmpty();

        // 8. Independent document remains active in USER_A's user document list and absent from Matter A
        List<UserDocumentResponse> userADocs = userDocumentStorageService.listDocuments(USER_A, null);
        assertThat(userADocs).extracting(UserDocumentResponse::documentId)
                .containsExactlyInAnyOrder(docA, docC, independentDoc)
                .doesNotContain(docB);
    }

    @Test
    @DisplayName("Mixed Matter defensive check: even if a repository mock returns a soft-deleted doc, Matter consumers exclude it")
    void defensiveFilterExcludesDeletedDocsEvenFromUnfilteredMocks() {
        WorkspaceDocument docA = buildDoc(matterId, USER_A, "Active_Contract.pdf", DocumentType.CONTRACT_AGREEMENT, null, IngestionStatus.READY);
        WorkspaceDocument docB = buildDoc(matterId, USER_A, "Deleted_Notice.pdf", DocumentType.JUDGMENT_PRECEDENT, Instant.now(), IngestionStatus.DELETED);
        WorkspaceDocument docC = buildDoc(matterId, USER_A, "Active_Precedent.pdf", DocumentType.JUDGMENT_PRECEDENT, null, IngestionStatus.READY);

        WorkspaceDocumentRepository rawRepo = mock(WorkspaceDocumentRepository.class);
        when(rawRepo.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(matterId, USER_A))
                .thenReturn(List.of(docA, docB, docC));
        when(rawRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(matterId, USER_A))
                .thenReturn(List.of(docA, docB, docC));

        WorkspaceOrchestratorService orch = new WorkspaceOrchestratorService(
                workspaceRepository, rawRepo, pageRepository,
                new FactReconcilerService(), mock(TriagePipelineOrchestrator.class),
                null, null, null, savedAuthorityRepository, draftRepository, argumentSheetRepository, null
        );
        assertThat(orch.listWorkspaceDocuments(matterId, USER_A))
                .extracting(WorkspaceDocumentDTO::documentId)
                .containsExactly(docA.getDocumentId(), docC.getDocumentId());

        WorkspaceUploadedPrecedentProvider prov = new WorkspaceUploadedPrecedentProvider(rawRepo);
        assertThat(prov.resolveVerifiedPrecedents(matterWorkspace))
                .extracting(VerifiedPrecedentAuthority::authorityId)
                .containsExactly(docC.getDocumentId().toString());
    }

    private UUID initiateAndConfirmMatterDoc(
            String fileName,
            String mimeType,
            DocumentType type,
            UUID wsId,
            Instant createdAt
    ) {
        InitiateDocumentUploadResponse init = userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest(fileName, mimeType, 1024L, wsId, type)
        );
        UserDocumentResponse confirmed = userDocumentStorageService.confirmUpload(USER_A, init.documentId());
        WorkspaceDocument stored = docStore.get(confirmed.documentId());
        stored.setCreatedAt(createdAt);
        return confirmed.documentId();
    }

    private void enrichDocForRetrieval(
            UUID docId,
            String fileName,
            DocumentType type,
            String topicKey,
            String pageText
    ) {
        WorkspaceDocument doc = docStore.get(docId);
        doc.setFileName(fileName);
        doc.setDocumentType(type);
        doc.setIngestionStatus(IngestionStatus.READY);
        doc.setIncludedInCaseContext(true);
        doc.setTotalPages(1);
        doc.setProcessedPages(1);
        doc.setOkfManifest(new DocumentOkfManifest(
                pageText,
                List.of("Sharma"),
                List.of("2026-12-01"),
                List.of("INR 1,00,000"),
                Map.of(topicKey, List.of(1))
        ));
        IracBrief irac = type == DocumentType.JUDGMENT_PRECEDENT
                ? new IracBrief("Issue", List.of("Prop 1"), List.of("Sec 2(11) CPA"), pageText, "Allowed")
                : null;
        doc.setStructuredSummary(new StructuredDocumentSummary(
                type,
                fileName,
                pageText,
                List.of("Event 1"),
                List.of("Sharma"),
                List.of("INR 1,00,000"),
                irac
        ));
        WorkspaceDocumentPage page = new WorkspaceDocumentPage();
        page.setPageId(UUID.randomUUID());
        page.setDocumentId(docId);
        page.setWorkspaceId(matterId);
        page.setPageNumber(1);
        page.setPageMarkdown(pageText);
        pageStore.put(docId, List.of(page));
    }

    private WorkspaceDocument buildDoc(
            UUID wsId,
            String user,
            String fileName,
            DocumentType type,
            Instant deletedAt,
            IngestionStatus status
    ) {
        WorkspaceDocument d = new WorkspaceDocument();
        d.setWorkspaceId(wsId);
        d.setClerkUserId(user);
        d.setFileName(fileName);
        d.setDocumentType(type);
        d.setDeletedAt(deletedAt);
        d.setIngestionStatus(status);
        d.setIncludedInCaseContext(deletedAt == null);
        return d;
    }
}
