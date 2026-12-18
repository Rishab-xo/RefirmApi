package com.app.refirm.core;

import com.app.refirm.arguments.domain.*;
import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.arguments.service.*;
import com.app.refirm.core.service.BriefGenerationService;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.triage.domain.StatuteType;
import com.app.refirm.triage.dto.FactChecklist;
import com.app.refirm.triage.dto.TriageEvaluation;
import com.app.refirm.triage.entities.ConversationTurn;
import com.app.refirm.triage.entities.LegalCategory;
import com.app.refirm.triage.entities.TriageSession;
import com.app.refirm.triage.repo.TriageSessionRepo;
import com.app.refirm.triage.service.TriageService;
import com.app.refirm.workspace.controller.dto.WorkspacePromptRequest;
import com.app.refirm.workspace.controller.dto.WorkspacePromptResponse;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.domain.PromptExecutionMode;
import com.app.refirm.workspace.domain.WorkspaceChatResponse;
import com.app.refirm.workspace.domain.WorkspaceMode;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.WorkspaceAssistantService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspacePromptRouterService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("Neon Optimization Step 2: Transaction Boundary & Concurrency Tests")
class NeonStep2TransactionBoundaryTest {

    private static final class RecordingTransactionOperations implements TransactionOperations {
        private boolean insideTx = false;
        private int executeCount = 0;

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            executeCount++;
            insideTx = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                insideTx = false;
            }
        }

        boolean isInsideTx() {
            return insideTx;
        }

        int getExecuteCount() {
            return executeCount;
        }
    }

    @Test
    @DisplayName("A2: generateArgumentSheet runs LLM outside TransactionOperations and saves inside")
    void generateArgumentSheet_llmOutsideTransaction() {
        RecordingTransactionOperations txOps = new RecordingTransactionOperations();
        List<String> timeline = new ArrayList<>();

        LegalWorkspaceRepository workspaceRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceArgumentSheetRepository sheetRepo = mock(WorkspaceArgumentSheetRepository.class);
        ChatClient chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        UUID workspaceId = UUID.randomUUID();
        String clerkUserId = "user_a2";
        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(LegalDomain.CONSUMER);
        workspace.setTitle("Defective Appliance");

        when(workspaceRepo.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenAnswer(inv -> {
            assertFalse(txOps.isInsideTx());
            timeline.add("READ");
            return Optional.of(workspace);
        });
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(sheetRepo.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());

        when(chatClient.prompt().system(anyString()).user(anyString()).call().content()).thenAnswer(inv -> {
            assertFalse(txOps.isInsideTx(), "ChatClient call must not run inside a transaction");
            timeline.add("LLM");
            return "### Opening Submissions\n\nMay it please this Hon'ble Forum, the Complainant submits.";
        });

        when(sheetRepo.save(any(WorkspaceArgumentSheet.class))).thenAnswer(inv -> {
            assertTrue(txOps.isInsideTx(), "Final save must run inside TransactionOperations");
            timeline.add("WRITE");
            return inv.getArgument(0);
        });

        ArgumentPrepService service = new ArgumentPrepService(
                workspaceRepo, docRepo, sheetRepo,
                new WorkspaceUploadedPrecedentProvider(docRepo),
                new AuthorityFirewallSanitizer(),
                new ArgumentMarkdownRenderer(),
                chatClient,
                new ObjectMapper(),
                null, null, null, null, null,
                txOps
        );

        WorkspaceArgumentSheet result = service.generateArgumentSheet(
                workspaceId, clerkUserId, PartyPerspective.CLAIMANT_PETITIONER, "Prepare consumer complaint arguments"
        );

        assertNotNull(result);
        assertEquals(1, txOps.getExecuteCount());
        assertEquals(List.of("READ", "LLM", "WRITE"), timeline);
    }

    @Test
    @DisplayName("A3: appendTargetedRebuttal runs LLM outside tx and applies rebuttal to fresh locked entity")
    void appendTargetedRebuttal_happyPath_usesFreshLockedEntity() {
        RecordingTransactionOperations txOps = new RecordingTransactionOperations();
        List<String> timeline = new ArrayList<>();

        LegalWorkspaceRepository workspaceRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceArgumentSheetRepository sheetRepo = mock(WorkspaceArgumentSheetRepository.class);
        ChatClient chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        UUID workspaceId = UUID.randomUUID();
        UUID sheetId = UUID.randomUUID();
        String clerkUserId = "user_a3";

        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(LegalDomain.CONSUMER);

        ArgumentDossier baseDossier = new ArgumentDossier("Pitch", List.of(), List.of(), List.of(), List.of(), List.of());

        WorkspaceArgumentSheet staleSheet = new WorkspaceArgumentSheet();
        staleSheet.setSheetId(sheetId);
        staleSheet.setWorkspaceId(workspaceId);
        staleSheet.setClerkUserId(clerkUserId);
        staleSheet.setTitle("Sheet");
        staleSheet.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        staleSheet.setVersion(2);
        staleSheet.setArgumentDossier(baseDossier);

        WorkspaceArgumentSheet freshSheet = new WorkspaceArgumentSheet();
        freshSheet.setSheetId(sheetId);
        freshSheet.setWorkspaceId(workspaceId);
        freshSheet.setClerkUserId(clerkUserId);
        freshSheet.setTitle("Sheet");
        freshSheet.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        freshSheet.setVersion(2);
        freshSheet.setArgumentDossier(baseDossier);

        when(sheetRepo.findBySheetIdAndWorkspaceIdAndClerkUserId(sheetId, workspaceId, clerkUserId)).thenAnswer(inv -> {
            assertFalse(txOps.isInsideTx());
            timeline.add("READ");
            return Optional.of(staleSheet);
        });
        when(workspaceRepo.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());

        when(chatClient.prompt().system(anyString()).user(anyString()).call().entity(RebuttalMatrixItem.class))
                .thenAnswer(inv -> {
                    assertFalse(txOps.isInsideTx(), "Rebuttal LLM call must not run inside a transaction");
                    timeline.add("LLM");
                    return new RebuttalMatrixItem("REB_1", "Limitation bar", "Counter submission", "Section 100 CPA 2019");
                });

        when(sheetRepo.findBySheetIdAndWorkspaceIdAndClerkUserIdForUpdate(sheetId, workspaceId, clerkUserId))
                .thenAnswer(inv -> {
                    assertTrue(txOps.isInsideTx());
                    timeline.add("LOCK");
                    return Optional.of(freshSheet);
                });
        when(sheetRepo.save(any(WorkspaceArgumentSheet.class))).thenAnswer(inv -> {
            assertTrue(txOps.isInsideTx());
            timeline.add("WRITE");
            return inv.getArgument(0);
        });

        ArgumentPrepService service = new ArgumentPrepService(
                workspaceRepo, docRepo, sheetRepo,
                new WorkspaceUploadedPrecedentProvider(docRepo),
                new AuthorityFirewallSanitizer(),
                new ArgumentMarkdownRenderer(),
                chatClient,
                new ObjectMapper(),
                null, null, null, null, null,
                txOps
        );

        WorkspaceArgumentSheet saved = service.appendTargetedRebuttal(workspaceId, sheetId, clerkUserId, "Barred by limitation");

        assertSame(freshSheet, saved);
        assertEquals(3, saved.getVersion());
        assertEquals(1, saved.getArgumentDossier().rebuttalMatrix().size());
        assertEquals(List.of("READ", "LLM", "LOCK", "WRITE"), timeline);
        verify(sheetRepo, never()).save(staleSheet);
    }

    @Test
    @DisplayName("A3: appendTargetedRebuttal throws 409 CONFLICT when sheet version changed mid-flight")
    void appendTargetedRebuttal_concurrentEdit_throws409() {
        RecordingTransactionOperations txOps = new RecordingTransactionOperations();

        LegalWorkspaceRepository workspaceRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceArgumentSheetRepository sheetRepo = mock(WorkspaceArgumentSheetRepository.class);
        ChatClient chatClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);

        UUID workspaceId = UUID.randomUUID();
        UUID sheetId = UUID.randomUUID();
        String clerkUserId = "user_a3_conflict";

        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);

        ArgumentDossier baseDossier = new ArgumentDossier("Pitch", List.of(), List.of(), List.of(), List.of(), List.of());

        WorkspaceArgumentSheet snapshotSheet = new WorkspaceArgumentSheet();
        snapshotSheet.setSheetId(sheetId);
        snapshotSheet.setWorkspaceId(workspaceId);
        snapshotSheet.setClerkUserId(clerkUserId);
        snapshotSheet.setVersion(2);
        snapshotSheet.setArgumentDossier(baseDossier);

        WorkspaceArgumentSheet concurrentlyEdited = new WorkspaceArgumentSheet();
        concurrentlyEdited.setSheetId(sheetId);
        concurrentlyEdited.setWorkspaceId(workspaceId);
        concurrentlyEdited.setClerkUserId(clerkUserId);
        concurrentlyEdited.setVersion(3);
        concurrentlyEdited.setArgumentDossier(baseDossier);

        when(sheetRepo.findBySheetIdAndWorkspaceIdAndClerkUserId(sheetId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(snapshotSheet));
        when(workspaceRepo.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of());
        when(chatClient.prompt().system(anyString()).user(anyString()).call().entity(RebuttalMatrixItem.class))
                .thenReturn(new RebuttalMatrixItem("REB_1", "Contention", "Counter", "Section 100 CPA"));
        when(sheetRepo.findBySheetIdAndWorkspaceIdAndClerkUserIdForUpdate(sheetId, workspaceId, clerkUserId))
                .thenReturn(Optional.of(concurrentlyEdited));

        ArgumentPrepService service = new ArgumentPrepService(
                workspaceRepo, docRepo, sheetRepo,
                new WorkspaceUploadedPrecedentProvider(docRepo),
                new AuthorityFirewallSanitizer(),
                new ArgumentMarkdownRenderer(),
                chatClient,
                new ObjectMapper(),
                null, null, null, null, null,
                txOps
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.appendTargetedRebuttal(workspaceId, sheetId, clerkUserId, "Contention"));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(sheetRepo, never()).save(any());
    }

    @Test
    @DisplayName("A4: processIntakeMessage runs LLMs outside tx, appends to fresh session, and preserves complete/emergency latches")
    void processIntakeMessage_llmOutsideTx_andPreservesConcurrentLatches() {
        RecordingTransactionOperations txOps = new RecordingTransactionOperations();
        List<String> timeline = new ArrayList<>();

        ChatClient lunaClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient extractionClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        ChatClient conversationClient = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        ChatMemory chatMemory = mock(ChatMemory.class);
        TriageSessionRepo sessionRepo = mock(TriageSessionRepo.class);
        LegalRetrievalService retrievalService = mock(LegalRetrievalService.class);
        BriefGenerationService briefService = mock(BriefGenerationService.class);

        UUID sessionId = UUID.randomUUID();
        String clerkUserId = "user_a4";

        TriageSession initialSession = new TriageSession();
        initialSession.setSessionId(sessionId);
        initialSession.setClerkUserId(clerkUserId);
        initialSession.setComplete(false);
        initialSession.setEmergency(false);
        initialSession.setStatus("IN_PROGRESS");

        TriageSession freshSession = new TriageSession();
        freshSession.setSessionId(sessionId);
        freshSession.setClerkUserId(clerkUserId);
        freshSession.setComplete(true); // force-completed concurrently during LLM call
        freshSession.setEmergency(true); // emergency latched concurrently
        freshSession.setStatus("READY_FOR_DRAFTING");
        freshSession.getChatHistory().add(new ConversationTurn("SYSTEM", "[FORCE_COMPLETE]", Instant.now()));

        when(sessionRepo.findById(sessionId)).thenAnswer(inv -> {
            assertTrue(txOps.isInsideTx(), "Phase 1 getOrCreateSession must run inside tx");
            timeline.add("READ_TX");
            return Optional.of(initialSession);
        });

        when(extractionClient.prompt().options(any()).system(anyString()).user(anyString()).call().entity(TriageEvaluation.class))
                .thenAnswer(inv -> {
                    assertFalse(txOps.isInsideTx(), "Extraction LLM must not run inside a transaction");
                    timeline.add("LLM_EXTRACT");
                    return new TriageEvaluation(
                            false, "", LegalCategory.CONSUMER, false,
                            List.of("Defective product"),
                            new FactChecklist(Map.of("issue", "defective"), List.of("date"), 40)
                    );
                });

        when(conversationClient.prompt().options(any()).system(anyString()).user(anyString())
                .advisors(any(org.springframework.ai.chat.client.advisor.api.Advisor.class))
                .advisors(any(java.util.function.Consumer.class))
                .call().content())
                .thenAnswer(inv -> {
                    assertFalse(txOps.isInsideTx(), "Conversation LLM must not run inside a transaction");
                    timeline.add("LLM_CONVERSE");
                    return "When did you purchase the product?";
                });

        when(sessionRepo.findBySessionIdForUpdate(sessionId)).thenAnswer(inv -> {
            assertTrue(txOps.isInsideTx(), "Phase 3 lock must run inside tx");
            timeline.add("LOCK_TX");
            return Optional.of(freshSession);
        });
        when(sessionRepo.save(any(TriageSession.class))).thenAnswer(inv -> {
            assertTrue(txOps.isInsideTx());
            timeline.add("WRITE_TX");
            return inv.getArgument(0);
        });

        TriageService triageService = new TriageService(
                lunaClient, extractionClient, conversationClient, chatMemory,
                sessionRepo, new ObjectMapper(), retrievalService, briefService, txOps
        );

        triageService.processIntakeMessage(sessionId, clerkUserId, "My phone is defective");

        assertEquals(2, txOps.getExecuteCount());
        assertEquals(List.of("READ_TX", "LLM_EXTRACT", "LLM_CONVERSE", "LOCK_TX", "WRITE_TX"), timeline);

        verify(sessionRepo).save(freshSession);
        verify(sessionRepo, never()).save(initialSession);

        assertEquals(3, freshSession.getChatHistory().size());
        assertEquals("USER", freshSession.getChatHistory().get(1).getRole());
        assertEquals("AI", freshSession.getChatHistory().get(2).getRole());
        assertTrue(freshSession.isComplete(), "Concurrent completion must not be reverted");
        assertEquals("READY_FOR_DRAFTING", freshSession.getStatus());
        assertTrue(freshSession.isEmergency(), "Concurrent emergency latch must never be cleared");
    }

    @Test
    @DisplayName("A1: handlePrompt re-loads workspace with FOR UPDATE in Phase 3 and does not duplicate assistant AI turn")
    void handlePrompt_reloadsFreshWorkspaceAndAvoidsDuplicateTurn() {
        RecordingTransactionOperations txOps = new RecordingTransactionOperations();

        LegalWorkspaceRepository workspaceRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceOrchestratorService orchestratorService = mock(WorkspaceOrchestratorService.class);
        WorkspaceAssistantService assistantService = mock(WorkspaceAssistantService.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);

        UUID workspaceId = UUID.randomUUID();
        String clerkUserId = "user_a1";
        String answerText = "Under Section 35 of CPA 2019, you can file before the District Commission.";

        LegalWorkspace staleWorkspace = new LegalWorkspace();
        staleWorkspace.setWorkspaceId(workspaceId);
        staleWorkspace.setClerkUserId(clerkUserId);
        staleWorkspace.setMode(WorkspaceMode.QUICK_CONSULT);
        staleWorkspace.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        staleWorkspace.setPrimaryDomain(LegalDomain.CONSUMER);

        LegalWorkspace freshWorkspace = new LegalWorkspace();
        freshWorkspace.setWorkspaceId(workspaceId);
        freshWorkspace.setClerkUserId(clerkUserId);
        freshWorkspace.setMode(WorkspaceMode.QUICK_CONSULT);
        freshWorkspace.setPartyPerspective(PartyPerspective.CLAIMANT_PETITIONER);
        freshWorkspace.setPrimaryDomain(LegalDomain.CONSUMER);
        freshWorkspace.getChatHistory().add(new ConversationTurn("USER", "What is the forum?", Instant.now()));
        freshWorkspace.getChatHistory().add(new ConversationTurn("AI", answerText, Instant.now()));

        when(workspaceRepo.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId))
                .thenReturn(Optional.of(staleWorkspace));
        when(docRepo.countByWorkspaceIdAndDeletedAtIsNull(workspaceId)).thenReturn(0L);
        when(assistantService.askWorkspaceQuestion(workspaceId, clerkUserId, "What is the forum?"))
                .thenAnswer(inv -> {
                    assertFalse(txOps.isInsideTx(), "Assistant LLM call must not run inside router transaction");
                    return new WorkspaceChatResponse(answerText, List.of(), 1);
                });
        when(workspaceRepo.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId))
                .thenAnswer(inv -> {
                    assertTrue(txOps.isInsideTx(), "Phase 3 FOR UPDATE must run inside TransactionOperations");
                    return Optional.of(freshWorkspace);
                });
        when(workspaceRepo.save(freshWorkspace)).thenAnswer(inv -> {
            assertTrue(txOps.isInsideTx());
            return freshWorkspace;
        });

        WorkspacePromptRouterService router = new WorkspacePromptRouterService(
                workspaceRepo, orchestratorService, assistantService,
                null, null, null, docRepo, txOps
        );

        WorkspacePromptResponse response = router.handlePrompt(
                workspaceId,
                clerkUserId,
                new WorkspacePromptRequest("What is the forum?", PromptExecutionMode.QUERY, "English", null, PartyPerspective.CLAIMANT_PETITIONER, null)
        );

        assertNotNull(response);
        assertEquals(answerText, response.answerMarkdown());
        assertEquals(1, txOps.getExecuteCount());
        verify(workspaceRepo).findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId);
        verify(workspaceRepo).save(freshWorkspace);
        verify(workspaceRepo, never()).save(staleWorkspace);
        assertEquals(2, freshWorkspace.getChatHistory().size(), "Assistant AI turn must not be duplicated");
    }
}
