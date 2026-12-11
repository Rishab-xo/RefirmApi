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
import com.app.refirm.inspector.service.AuthorityDrawerService;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.controller.dto.DocumentDownloadUrlResponse;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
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
import com.app.refirm.workspace.ingestion.DocumentOkfIndexer;
import com.app.refirm.workspace.ingestion.DocumentPageExtractor;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.CaseDocumentOkfRetriever;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.StorageObjectDeleter;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class Phase8SecurityAndE2EVerificationTest {

    private static final String USER_A = "user_clerk_alpha";
    private static final String USER_B = "user_clerk_beta";
    private static final String BUCKET = "refirmai-user-docs-prod-test";
    private static final long MAX_BYTES = 78_643_200L;

    private UUID matterAId;
    private UUID matterBId;
    private UUID matterUserBId;
    private LegalWorkspace matterA;
    private LegalWorkspace matterB;
    private LegalWorkspace matterUserB;

    private Map<UUID, WorkspaceDocument> docStore;
    private Map<UUID, List<WorkspaceDocumentPage>> pageStore;
    private Map<String, byte[]> fakeS3Objects;
    private Map<String, String> fakeS3ContentTypes;

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceDocumentPageRepository pageRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceArgumentSheetRepository argumentSheetRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private WorkspaceStoragePort storagePort;
    private WorkspaceAsyncIngestionService asyncIngestionService;
    private UserDocumentStorageService userDocumentStorageService;
    private WorkspaceOrchestratorService orchestratorService;
    private MatterDashboardService matterDashboardService;
    private CaseDocumentOkfRetriever okfRetriever;
    private WorkspaceUploadedPrecedentProvider uploadedPrecedentProvider;
    private AuthorityDrawerService authorityDrawerService;
    private ArgumentPrepService argumentPrepService;

    @BeforeEach
    void setUp() {
        matterAId = UUID.randomUUID();
        matterBId = UUID.randomUUID();
        matterUserBId = UUID.randomUUID();

        matterA = buildMatter(matterAId, USER_A, "Alpha Matter A");
        matterB = buildMatter(matterBId, USER_A, "Alpha Matter B");
        matterUserB = buildMatter(matterUserBId, USER_B, "Beta Matter");

        docStore = new ConcurrentHashMap<>();
        pageStore = new ConcurrentHashMap<>();
        fakeS3Objects = new ConcurrentHashMap<>();
        fakeS3ContentTypes = new ConcurrentHashMap<>();

        workspaceRepository = mock(LegalWorkspaceRepository.class);
        // deleteWorkspace now locks the workspace row first; mirror the ownership-scoped lookup.
        when(workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(any(UUID.class), anyString()))
                .thenAnswer(inv -> workspaceRepository.findByWorkspaceIdAndClerkUserId(inv.getArgument(0), inv.getArgument(1)));
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID wsId = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    if (matterAId.equals(wsId) && USER_A.equals(u)) return Optional.of(matterA);
                    if (matterBId.equals(wsId) && USER_A.equals(u)) return Optional.of(matterB);
                    if (matterUserBId.equals(wsId) && USER_B.equals(u)) return Optional.of(matterUserB);
                    return Optional.empty();
                });

        documentRepository = mock(WorkspaceDocumentRepository.class);
        when(documentRepository.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            docStore.put(d.getDocumentId(), d);
            return d;
        });
        when(documentRepository.findById(any(UUID.class)))
                .thenAnswer(inv -> Optional.ofNullable(docStore.get(inv.getArgument(0))));
        when(documentRepository.findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    WorkspaceDocument d = docStore.get(id);
                    return (d != null && u.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            ? Optional.of(d)
                            : Optional.empty();
                });
        when(documentRepository.findByDocumentIdAndWorkspaceIdAndClerkUserIdAndDeletedAtIsNull(
                any(UUID.class), any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    UUID ws = inv.getArgument(1);
                    String u = inv.getArgument(2);
                    WorkspaceDocument d = docStore.get(id);
                    return (d != null && ws.equals(d.getWorkspaceId()) && u.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            ? Optional.of(d)
                            : Optional.empty();
                });
        when(documentRepository.findByClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(anyString()))
                .thenAnswer(inv -> {
                    String u = inv.getArgument(0);
                    return docStore.values().stream()
                            .filter(d -> u.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt).reversed())
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(
                any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && u.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt).reversed())
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(
                any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && u.equals(d.getClerkUserId()) && d.getDeletedAt() == null)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && u.equals(d.getClerkUserId())
                                    && d.getDeletedAt() == null && d.getIngestionStatus() != IngestionStatus.DELETED)
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.findAllByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && u.equals(d.getClerkUserId()))
                            .sorted(Comparator.comparing(WorkspaceDocument::getCreatedAt))
                            .toList();
                });
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
                any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID ws = inv.getArgument(0);
                    String u = inv.getArgument(1);
                    return docStore.values().stream()
                            .filter(d -> ws.equals(d.getWorkspaceId()) && u.equals(d.getClerkUserId())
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
        when(documentRepository.countByStorageObjectKey(anyString()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    return docStore.values().stream()
                            .filter(d -> key.equals(d.getStorageObjectKey()))
                            .count();
                });
        when(documentRepository.findByStorageDeletePendingTrueOrderByDeletedAtAsc())
                .thenAnswer(inv -> docStore.values().stream()
                        .filter(WorkspaceDocument::isStorageDeletePending)
                        .sorted(Comparator.comparing(d -> d.getDeletedAt() != null ? d.getDeletedAt() : Instant.EPOCH))
                        .toList());
        when(documentRepository.lockActiveDocumentsByStorageObjectKey(anyString())).thenReturn(List.of());

        pageRepository = mock(WorkspaceDocumentPageRepository.class);
        when(pageRepository.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(any(UUID.class), anyCollection()))
                .thenAnswer(inv -> pageStore.getOrDefault(inv.getArgument(0), List.of()));
        when(pageRepository.findByDocumentIdOrderByPageNumberAsc(any(UUID.class)))
                .thenAnswer(inv -> pageStore.getOrDefault(inv.getArgument(0), List.of()));
        when(pageRepository.saveAll(any())).thenAnswer(inv -> {
            List<WorkspaceDocumentPage> pages = inv.getArgument(0);
            for (WorkspaceDocumentPage p : pages) {
                pageStore.computeIfAbsent(p.getDocumentId(), k -> new ArrayList<>()).add(p);
            }
            return pages;
        });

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
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedUpload(
                        "https://s3.ap-south-1.amazonaws.com/" + BUCKET + "/" + inv.getArgument(0) + "?X-Amz-Expires=900",
                        Map.of("Content-Type", inv.getArgument(1)),
                        900L
                ));
        when(storagePort.generatePresignedGetUrl(anyString(), any(), any(), any(Duration.class)))
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedDownload(
                        "https://s3.ap-south-1.amazonaws.com/" + BUCKET + "/" + inv.getArgument(0) + "?response-content-disposition=attachment",
                        900L
                ));
        when(storagePort.exists(anyString())).thenAnswer(inv -> fakeS3Objects.containsKey(inv.getArgument(0)));
        when(storagePort.headObject(anyString())).thenAnswer(inv -> {
            String k = inv.getArgument(0);
            byte[] bytes = fakeS3Objects.get(k);
            if (bytes == null) {
                throw new IllegalStateException("Missing in fake S3: " + k);
            }
            return new WorkspaceStoragePort.StoredObjectHead(bytes.length, fakeS3ContentTypes.getOrDefault(k, "application/pdf"));
        });
        when(storagePort.downloadBytes(anyString())).thenAnswer(inv -> fakeS3Objects.get(inv.getArgument(0)));
        doAnswer(inv -> {
            String k = inv.getArgument(0);
            fakeS3Objects.remove(k);
            fakeS3ContentTypes.remove(k);
            return null;
        }).when(storagePort).deleteObject(anyString());

        DocumentPageExtractor extractor = (fileName, bytes) -> List.of();
        DocumentOkfIndexer indexer = mock(DocumentOkfIndexer.class);
        asyncIngestionService = new WorkspaceAsyncIngestionService(
                workspaceRepository, documentRepository, pageRepository, new FactReconcilerService(),
                extractor, new OcrQualityGate(), indexer, null, null, storagePort, null, null,
                900L, Executors.newSingleThreadExecutor(), true
        );
        userDocumentStorageService = new UserDocumentStorageService(
                workspaceRepository, documentRepository, storagePort, asyncIngestionService, null, 900L, MAX_BYTES
        );
        StorageObjectDeleter deleter = key -> storagePort.deleteObject(key);
        orchestratorService = new WorkspaceOrchestratorService(
                workspaceRepository, documentRepository, pageRepository, new FactReconcilerService(),
                mock(TriagePipelineOrchestrator.class), null, null, null,
                savedAuthorityRepository, draftRepository, argumentSheetRepository, null, null, deleter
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
        ChatClient chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        when(chatClient.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("{\"pitch\":\"Submission\",\"submissions\":[]}");
        argumentPrepService = new ArgumentPrepService(
                workspaceRepository, documentRepository, argumentSheetRepository,
                uploadedPrecedentProvider, new AuthorityFirewallSanitizer(),
                new ArgumentMarkdownRenderer(), chatClient, new ObjectMapper()
        );
    }

    @Test
    @DisplayName("E2E lifecycle & Matter isolation across USER_A (Matter_A, Matter_B, independent) and USER_B")
    void fullE2ELifecycleAndMultiTenantMatterIsolation() {
        // 1. Initiate & confirm Matter_A PDF, Matter_A DOCX, Matter_B PDF, Independent PDF for USER_A, and Matter_U_B PDF for USER_B
        InitiateDocumentUploadResponse matterAPdfInit = userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest("MatterA_Contract.pdf", "application/pdf", 128L, matterAId, DocumentType.CONTRACT_AGREEMENT)
        );
        assertThat(matterAPdfInit.storageKey()).isEqualTo("users/" + USER_A + "/documents/" + matterAPdfInit.documentId() + "/original");
        assertThat(matterAPdfInit.storageKey()).doesNotContain(matterAId.toString(), "MatterA_Contract", "derived");
        assertThat(docStore.get(matterAPdfInit.documentId()).getIngestionStatus()).isEqualTo(IngestionStatus.UPLOADING);

        // Simulate S3 upload
        fakeS3Objects.put(matterAPdfInit.storageKey(), new byte[128]);
        fakeS3ContentTypes.put(matterAPdfInit.storageKey(), "application/pdf");

        // Confirm Matter-linked PDF -> enters PENDING (async pipeline)
        UserDocumentResponse confirmedMatterPdf = userDocumentStorageService.confirmUpload(USER_A, matterAPdfInit.documentId());
        assertThat(confirmedMatterPdf.ingestionStatus()).isEqualTo(IngestionStatus.PENDING);

        // Matter-linked Office document -> READY without inventing fake OCR pages
        UUID matterADocx = initiateAndConfirm(USER_A, matterAId, "Draft_Reply.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", DocumentType.LEGAL_NOTICE);
        assertThat(docStore.get(matterADocx).getIngestionStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(pageStore.getOrDefault(matterADocx, List.of())).isEmpty();

        // Matter_B & Independent docs for USER_A, plus Matter_U_B for USER_B
        UUID matterBPdf = initiateAndConfirm(USER_A, matterBId, "MatterB_Secret.pdf", "application/pdf", DocumentType.EVIDENCE_OTHER);
        UUID indiePdf = initiateAndConfirm(USER_A, null, "Personal_ID.pdf", "application/pdf", DocumentType.EVIDENCE_OTHER);
        UUID userBDoc = initiateAndConfirm(USER_B, matterUserBId, "Beta_Case.pdf", "application/pdf", DocumentType.EVIDENCE_OTHER);
        assertThat(docStore.get(indiePdf).getWorkspaceId()).isNull();
        assertThat(docStore.get(indiePdf).getIngestionStatus()).isEqualTo(IngestionStatus.READY);

        // Matter_A listing & dashboard only see Matter_A documents (never Matter_B, independent, or USER_B)
        List<UserDocumentResponse> matterADocs = userDocumentStorageService.listDocuments(USER_A, matterAId);
        assertThat(matterADocs).extracting(UserDocumentResponse::documentId)
                .containsExactlyInAnyOrder(matterAPdfInit.documentId(), matterADocx)
                .doesNotContain(matterBPdf, indiePdf, userBDoc);

        MatterDashboardDTOs.MatterDashboardResponse dashA = matterDashboardService.getDashboard(matterAId, USER_A);
        assertThat(dashA.files()).extracting(f -> f.documentId())
                .containsExactlyInAnyOrder(matterAPdfInit.documentId(), matterADocx)
                .doesNotContain(matterBPdf, indiePdf, userBDoc);

        // Download works for owner and returns short-lived URL; USER_B is rejected (IDOR)
        DocumentDownloadUrlResponse downloadA = userDocumentStorageService.getDownloadUrl(USER_A, matterAPdfInit.documentId());
        assertThat(downloadA.expiresInSeconds()).isEqualTo(900L);
        assertThat(downloadA.fileName()).isEqualTo("MatterA_Contract.pdf");
        assertThrows(ResponseStatusException.class, () -> userDocumentStorageService.getDownloadUrl(USER_B, matterAPdfInit.documentId()));

        // Template recommendation & OKF & Precedents scoped strictly to Matter_A
        TemplateRecommendationService recService = new TemplateRecommendationService(new TemplateRegistryService(new ObjectMapper()), documentRepository);
        assertThat(recService.recommendForWorkspace(matterA)).isNotNull();
        assertThat(uploadedPrecedentProvider.resolveVerifiedPrecedents(matterA)).isEmpty();

        // Delete Matter_A DOCX -> disappears from listing and cannot be downloaded
        userDocumentStorageService.deleteDocument(USER_A, matterADocx);
        assertThat(docStore.get(matterADocx).getDeletedAt()).isNotNull();
        assertThat(docStore.get(matterADocx).getIngestionStatus()).isEqualTo(IngestionStatus.DELETED);
        assertThat(docStore.get(matterADocx).isIncludedInCaseContext()).isFalse();
        assertThrows(ResponseStatusException.class, () -> userDocumentStorageService.getDownloadUrl(USER_A, matterADocx));
        assertThat(userDocumentStorageService.listDocuments(USER_A, matterAId))
                .extracting(UserDocumentResponse::documentId)
                .containsExactly(matterAPdfInit.documentId());
    }

    @Test
    @DisplayName("Rejects malicious filenames (including control chars / trailing null byte), mismatched MIME, boundary sizes, and unexpected S3 Content-Type")
    void validatesAttackInputsAndS3MetadataMismatch() {
        List<String> badNames = List.of(
                "../secret.pdf",
                "../../secret.pdf",
                "foo/../../secret.pdf",
                "foo\\bar.pdf",
                "secret.pdf\0",
                "secret\0.pdf",
                "a".repeat(252) + ".pdf",
                "README",
                "malware.exe"
        );
        for (String badName : badNames) {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> userDocumentStorageService.initiateUpload(
                            USER_A, new InitiateDocumentUploadRequest(badName, "application/pdf", 100L, null, null)
                    ));
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }

        // Uppercase extension is allowed
        InitiateDocumentUploadResponse upper = userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest("CONTRACT.PDF", "application/pdf", 1L, null, null)
        );
        assertThat(upper.documentId()).isNotNull();

        // Exactly max bytes allowed; > max bytes rejected
        InitiateDocumentUploadResponse atMax = userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest("max.pdf", "application/pdf", MAX_BYTES, null, null)
        );
        assertThat(atMax.documentId()).isNotNull();
        assertThrows(ResponseStatusException.class, () -> userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest("over.pdf", "application/pdf", MAX_BYTES + 1L, null, null)
        ));

        // Mismatched MIME on initiate
        assertThrows(ResponseStatusException.class, () -> userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest("photo.jpg", "application/pdf", 100L, null, null)
        ));
        assertThrows(ResponseStatusException.class, () -> userDocumentStorageService.initiateUpload(
                USER_A, new InitiateDocumentUploadRequest("notes.txt", "application/x-msdownload", 100L, null, null)
        ));

        // Unexpected S3 head content type on confirm rejected
        fakeS3Objects.put(upper.storageKey(), new byte[1]);
        fakeS3ContentTypes.put(upper.storageKey(), "text/html");
        ResponseStatusException contentTypeEx = assertThrows(ResponseStatusException.class,
                () -> userDocumentStorageService.confirmUpload(USER_A, upper.documentId()));
        assertThat(contentTypeEx.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(docStore.get(upper.documentId()).getIngestionStatus()).isEqualTo(IngestionStatus.UPLOADING);

        // S3 presign PUT failure marks UPLOADING row as FAILED cleanly (no orphan UPLOADING)
        when(storagePort.generatePresignedPutUrl(anyString(), anyString(), anyLong(), any()))
                .thenThrow(new DocumentStorageException("KMS key unavailable"));
        ResponseStatusException presignFailEx = assertThrows(ResponseStatusException.class,
                () -> userDocumentStorageService.initiateUpload(
                        USER_A, new InitiateDocumentUploadRequest("fail.pdf", "application/pdf", 100L, null, null)
                ));
        assertThat(presignFailEx.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(docStore.values()).noneMatch(d -> "fail.pdf".equals(d.getFileName()) && d.getIngestionStatus() == IngestionStatus.UPLOADING);
    }

    @Test
    @DisplayName("Full Matter purge collects both active and soft-deleted rows so no S3 blobs are orphaned")
    void workspacePurgeCollectsAllKeysIncludingSoftDeleted() {
        UUID activeDoc = initiateAndConfirm(USER_A, matterAId, "active.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", DocumentType.EVIDENCE_OTHER);
        UUID pendingDeleteDoc = initiateAndConfirm(USER_A, matterAId, "pending.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", DocumentType.EVIDENCE_OTHER);

        String activeKey = docStore.get(activeDoc).getStorageObjectKey();
        String pendingKey = docStore.get(pendingDeleteDoc).getStorageObjectKey();

        // Simulate S3 failure during delete of pendingDeleteDoc so storageDeletePending=true remains
        doThrow(new DocumentStorageException("Transient 503"))
                .doAnswer(inv -> {
                    fakeS3Objects.remove(pendingKey);
                    fakeS3ContentTypes.remove(pendingKey);
                    return null;
                })
                .when(storagePort).deleteObject(pendingKey);
        userDocumentStorageService.deleteDocument(USER_A, pendingDeleteDoc);
        assertThat(docStore.get(pendingDeleteDoc).isStorageDeletePending()).isTrue();
        assertThat(fakeS3Objects).containsKey(pendingKey);

        // Now purge Matter_A: deleteWorkspace must call findAllByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc
        // and clean up both activeKey and pendingKey once DB records are removed
        doAnswer(inv -> {
            UUID ws = inv.getArgument(0);
            String u = inv.getArgument(1);
            docStore.entrySet().removeIf(e -> ws.equals(e.getValue().getWorkspaceId()) && u.equals(e.getValue().getClerkUserId()));
            return null;
        }).when(documentRepository).deleteByWorkspaceIdAndClerkUserId(matterAId, USER_A);

        orchestratorService.deleteWorkspace(matterAId, USER_A);

        assertThat(fakeS3Objects).doesNotContainKey(activeKey);
        assertThat(fakeS3Objects).doesNotContainKey(pendingKey);
    }

    @Test
    @DisplayName("V4 SQL migration and DatabaseSchemaMigrationConfig stay aligned on nullable workspace_id, columns, indexes, and all 12 IngestionStatus values")
    void schemaConsistencyBetweenV4AndStartupConfig() throws Exception {
        String v4Sql = Files.readString(Path.of("src/main/resources/db/migration/V8__add_s3_user_document_storage_fields.sql"));
        String startupSql = Files.readString(Path.of("src/main/java/com/app/refirm/core/config/DatabaseSchemaMigrationConfig.java"));

        for (String expected : List.of(
                "ALTER COLUMN workspace_id DROP NOT NULL",
                "mime_type VARCHAR(150)",
                "file_size_bytes BIGINT",
                "storage_bucket VARCHAR(255)",
                "deleted_at TIMESTAMPTZ",
                "storage_delete_pending BOOLEAN NOT NULL DEFAULT FALSE",
                "idx_doc_user_active_created",
                "idx_doc_workspace_user_active",
                "idx_doc_storage_delete_pending"
        )) {
            assertThat(v4Sql).contains(expected);
            assertThat(startupSql).contains(expected);
        }

        for (IngestionStatus status : IngestionStatus.values()) {
            assertThat(v4Sql).contains("'" + status.name() + "'");
            assertThat(startupSql).contains("'" + status.name() + "'");
        }
    }

    private UUID initiateAndConfirm(
            String userId,
            UUID wsId,
            String fileName,
            String mimeType,
            DocumentType docType
    ) {
        InitiateDocumentUploadResponse init = userDocumentStorageService.initiateUpload(
                userId, new InitiateDocumentUploadRequest(fileName, mimeType, 512L, wsId, docType)
        );
        fakeS3Objects.put(init.storageKey(), new byte[512]);
        fakeS3ContentTypes.put(init.storageKey(), mimeType);
        userDocumentStorageService.confirmUpload(userId, init.documentId());
        return init.documentId();
    }

    private LegalWorkspace buildMatter(UUID wsId, String ownerId, String title) {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(ownerId);
        ws.setMode(WorkspaceMode.CASE_PROJECT);
        ws.setTitle(title);
        ws.setPrimaryDomain(LegalDomain.CONSUMER);
        ws.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        ws.setFactLedger(new CaseFactLedger(1, null, null, Collections.emptySet(), Instant.now()));
        return ws;
    }
}
