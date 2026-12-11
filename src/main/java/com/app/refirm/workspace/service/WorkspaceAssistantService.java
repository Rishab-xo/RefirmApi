package com.app.refirm.workspace.service;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.triage.entities.ConversationTurn;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.domain.PinnedPageCitation;
import com.app.refirm.workspace.domain.WorkspaceChatResponse;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Scoped legal Q&A assistant for workspaces.
 * Assembles Tier 1 (ledger + catalog + recent chat) and Tier 2 (Page-OKF retrieved page markdown)
 * to provide hyper-grounded, citation-backed answers without context bloat.
 */
@Service
public class WorkspaceAssistantService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceAssistantService.class);

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final CaseDocumentOkfRetriever okfRetriever;
    private final ChatClient chatClient;
    private final TransactionOperations transactionOperations;
    private final DocumentIntegrityPromptFormatter integrityFormatter;

    @Autowired
    public WorkspaceAssistantService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            CaseDocumentOkfRetriever okfRetriever,
            @Qualifier("conversationChatClient") ChatClient chatClient,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Autowired(required = false) DocumentIntegrityPromptFormatter integrityFormatter
    ) {
        this.workspaceRepository = workspaceRepository;
        this.documentRepository = documentRepository;
        this.okfRetriever = okfRetriever;
        this.chatClient = chatClient;
        this.transactionOperations = transactionOperations;
        this.integrityFormatter = integrityFormatter != null ? integrityFormatter : new DocumentIntegrityPromptFormatter();
    }

    public WorkspaceAssistantService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            CaseDocumentOkfRetriever okfRetriever,
            ChatClient chatClient,
            TransactionOperations transactionOperations
    ) {
        this(workspaceRepository, documentRepository, okfRetriever, chatClient, transactionOperations, null);
    }

    public WorkspaceAssistantService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            CaseDocumentOkfRetriever okfRetriever,
            ChatClient chatClient
    ) {
        this(workspaceRepository, documentRepository, okfRetriever, chatClient, null, null);
    }

    /**
     * Answers an advocate's case-specific inquiry grounded in the workspace's canonical ledger
     * and targeted Page-OKF pinned document pages.
     */
    public WorkspaceChatResponse askWorkspaceQuestion(UUID workspaceId, String clerkUserId, String userQuestion) {
        return askWorkspaceAssistant(workspaceId, clerkUserId, userQuestion);
    }

    public WorkspaceChatResponse askWorkspaceAssistant(UUID workspaceId, String clerkUserId, String userQuestion) {
        if (userQuestion == null || userQuestion.isBlank()) {
            throw new IllegalArgumentException("Question cannot be blank");
        }

        // 1. Load workspace, catalog, and pinned pages (short read step — no connection held across LLM I/O)
        AssistantContext context = executeInTransaction(() -> loadAssistantContext(workspaceId, clerkUserId, userQuestion));
        List<PinnedPageCitation> citations = buildCitations(context.activeDocuments(), context.pinnedPages());

        // 2. Assemble grounded multi-tier prompt and invoke ChatClient outside DB transaction
        String prompt = buildPrompt(context.workspace(), context.activeDocuments(), context.pinnedPages(), userQuestion);
        String answerMarkdown = invokeAssistantChat(prompt);

        // 3. Audit trail: atomically reload (when tx manager present) and append turns to chat history
        int factVersion = executeInTransaction(() -> persistConversationTurns(
                workspaceId, clerkUserId, context.workspace(), userQuestion, answerMarkdown
        ));

        return new WorkspaceChatResponse(answerMarkdown, citations, factVersion);
    }

    private AssistantContext loadAssistantContext(UUID workspaceId, String clerkUserId, String userQuestion) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found or access denied: " + workspaceId));

        List<WorkspaceDocument> activeDocuments = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId)
                .stream()
                .filter(WorkspaceDocument::isActive)
                .filter(doc -> doc.getIngestionStatus() != null && doc.getIngestionStatus().isUsable())
                .toList();

        List<WorkspaceDocumentPage> pinnedPages = okfRetriever.retrievePinnedPages(workspaceId, clerkUserId, userQuestion);
        return new AssistantContext(workspace, activeDocuments, pinnedPages);
    }

    private List<PinnedPageCitation> buildCitations(
            List<WorkspaceDocument> activeDocuments,
            List<WorkspaceDocumentPage> pinnedPages
    ) {
        Map<UUID, WorkspaceDocument> docMap = activeDocuments.stream()
                .collect(Collectors.toMap(WorkspaceDocument::getDocumentId, d -> d, (a, b) -> a));

        List<PinnedPageCitation> citations = new ArrayList<>();
        for (WorkspaceDocumentPage page : pinnedPages) {
            WorkspaceDocument doc = docMap.get(page.getDocumentId());
            String fileName = doc != null ? doc.getFileName() : "Document";
            String matchedTopic = resolveMatchedTopic(doc, page.getPageNumber());
            citations.add(new PinnedPageCitation(page.getDocumentId(), fileName, page.getPageNumber(), matchedTopic));
        }
        return citations;
    }

    private String resolveMatchedTopic(WorkspaceDocument doc, int pageNumber) {
        String matchedTopic = "Relevant Evidence";
        if (doc != null && doc.getOkfManifest() != null && doc.getOkfManifest().topicPagePins() != null) {
            for (Map.Entry<String, List<Integer>> entry : doc.getOkfManifest().topicPagePins().entrySet()) {
                if (entry.getValue() != null && entry.getValue().contains(pageNumber)) {
                    matchedTopic = entry.getKey();
                    break;
                }
            }
            if ("Relevant Evidence".equals(matchedTopic) && doc.getDocumentType() != null) {
                matchedTopic = doc.getDocumentType().name();
            }
        }
        return matchedTopic;
    }

    private String invokeAssistantChat(String prompt) {
        try {
            String answerMarkdown = chatClient.prompt().user(prompt).call().content();
            if (answerMarkdown == null || answerMarkdown.isBlank()) {
                return "No answer could be generated from the available case context.";
            }
            return answerMarkdown;
        } catch (Exception e) {
            log.error("Error invoking chatClient in askWorkspaceAssistant: {}", e.getMessage(), e);
            return "Assistant could not answer at this moment: " + e.getMessage();
        }
    }

    private int persistConversationTurns(
            UUID workspaceId,
            String clerkUserId,
            LegalWorkspace loadedWorkspace,
            String userQuestion,
            String answerMarkdown
    ) {
        LegalWorkspace workspace = (transactionOperations != null)
                ? workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId).orElse(loadedWorkspace)
                : loadedWorkspace;

        if (workspace.getChatHistory() == null) {
            workspace.setChatHistory(new ArrayList<>());
        }
        workspace.getChatHistory().add(new ConversationTurn("USER", userQuestion, Instant.now()));
        workspace.getChatHistory().add(new ConversationTurn("AI", answerMarkdown, Instant.now()));
        workspace.setUpdatedAt(Instant.now());
        workspaceRepository.save(workspace);

        return workspace.getFactLedger() != null ? workspace.getFactLedger().version() : 0;
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }

    private record AssistantContext(
            LegalWorkspace workspace,
            List<WorkspaceDocument> activeDocuments,
            List<WorkspaceDocumentPage> pinnedPages
    ) {}

    private String buildPrompt(
            LegalWorkspace workspace,
            List<WorkspaceDocument> activeDocuments,
            List<WorkspaceDocumentPage> pinnedPages,
            String userQuestion
    ) {
        PartyPerspective perspective = workspace.getPartyPerspective() != null
                ? workspace.getPartyPerspective()
                : PartyPerspective.CLAIMANT_PETITIONER;

        StringBuilder sb = new StringBuilder();
        sb.append("You are the Refirm Legal Assistant, a precise, hyper-grounded legal assistant assisting an advocate.\n");
        sb.append("Your client/workspace perspective is: ").append(perspective).append(".\n\n");

        sb.append("=== INSTRUCTIONS ===\n");
        sb.append("1. Answer the user's question directly, clearly, and authoritatively using the provided case facts and document pages.\n");
        sb.append("2. Ground all factual assertions strictly in the provided document catalog and pinned page extracts.\n");
        sb.append("3. Cite specific document names and page numbers in the format [FileName, Page X] whenever referring to facts from uploaded documents.\n");
        sb.append("4. Never invent dates, amounts, or statutory provisions not supported by the context.\n");
        sb.append("5. If the pinned pages do not contain the answer, state honestly what is missing or known from the ledger.\n");
        sb.append("6. Always cite relevant Indian statutory provisions accurately (e.g., Section 2(7) for consumer definition, Section 2(11) for deficiency in service, Section 2(47) for unfair trade practices, Section 35 for District Commission complaint, Section 69 for 2-year limitation period under the Consumer Protection Act, 2019).\n");
        sb.append("7. Under Section 2(7) of the Consumer Protection Act, 2019, consideration paid via a friend's card or third-party payment instrument on behalf of the consumer constitutes valid consideration; the third-party cardholder is NOT required to be joined as a co-complainant.\n");
        sb.append("8. If any retrieved page contains [ILLEGIBLE_PAGE_WARNING] or [ILLEGIBLE], explicitly warn the advocate which document name and page number(s) could not be read reliably rather than guessing missing details.\n\n");

        // Tier 1: Statute Pack from latest drafting context
        if (workspace.getLatestDraftingContext() != null && workspace.getLatestDraftingContext().statutePack() != null) {
            sb.append("=== TIER 1: STATUTE PACK & LEGAL FOUNDATION ===\n");
            for (StatutePin pin : workspace.getLatestDraftingContext().statutePack()) {
                sb.append("- ").append(pin.sectionNumber()).append(" (").append(pin.actName()).append("): ").append(pin.operativeText()).append("\n");
            }
            sb.append("\n");
        }

        // Tier 1: Canonical CaseFactLedger
        sb.append("=== TIER 1: CASE FACT LEDGER ===\n");
        CaseFactLedger ledger = workspace.getFactLedger();
        if (ledger != null) {
            sb.append("- Version: ").append(ledger.version()).append("\n");
            if (ledger.extractedFacts() != null) {
                ExtractedFacts ef = ledger.extractedFacts();
                sb.append("- Domain: ").append(ef.domain()).append("\n");
                sb.append("- Claimant: ").append(ef.claimant() != null ? ef.claimant().name() : "N/A").append("\n");
                sb.append("- Estimated Financial Loss: ").append(ef.estimatedFinancialLoss()).append("\n");
                sb.append("- Opposite Parties: ").append(ef.oppositeParties()).append("\n");
                sb.append("- Factual Anomalies: ").append(ef.factualAnomalies()).append("\n");
            }
            if (ledger.ruleEvaluationFacts() != null) {
                ExtractedFactsDTO rf = ledger.ruleEvaluationFacts();
                sb.append("- Rule Domain: ").append(rf.domain()).append("\n");
                sb.append("- Amount: ").append(rf.disputeAmount()).append("\n");
                sb.append("- Location: ").append(rf.location()).append("\n");
                sb.append("- Counterparty: ").append(rf.counterpartyType()).append("\n");
            }
            sb.append("- Lawyer Locked Fields: ").append(ledger.lawyerLockedFields()).append("\n");
        } else {
            sb.append("No fact ledger initialized.\n");
        }
        sb.append("\n");

        // Tier 1: Document Catalog
        sb.append("=== TIER 1: DOCUMENT CATALOG ===\n");
        if (activeDocuments == null || activeDocuments.isEmpty()) {
            sb.append("No uploaded documents in this workspace.\n");
        } else {
            for (WorkspaceDocument doc : activeDocuments) {
                sb.append("- Document: ").append(doc.getFileName())
                        .append(" (Type: ").append(doc.getDocumentType())
                        .append(", Total Pages: ").append(doc.getTotalPages()).append(")\n");
                if (doc.getOkfManifest() != null) {
                    sb.append("  Gist: ").append(doc.getOkfManifest().executiveGist()).append("\n");
                    sb.append("  Important Dates: ").append(doc.getOkfManifest().importantDates()).append("\n");
                    sb.append("  Monetary Amounts: ").append(doc.getOkfManifest().monetaryAmounts()).append("\n");
                }
            }
        }
        sb.append("\n");

        if (integrityFormatter != null) {
            String integrityHeader = integrityFormatter.formatIntegrityHeader(activeDocuments);
            if (!integrityHeader.isBlank()) {
                sb.append(integrityHeader).append("\n\n");
            }
        }

        // Tier 1: Last 6 Conversation Turns
        sb.append("=== TIER 1: RECENT CONVERSATION HISTORY ===\n");
        List<ConversationTurn> history = workspace.getChatHistory();
        if (history != null && !history.isEmpty()) {
            int startIdx = Math.max(0, history.size() - 6);
            for (int i = startIdx; i < history.size(); i++) {
                ConversationTurn turn = history.get(i);
                sb.append(turn.getRole()).append(": ").append(turn.getMessage()).append("\n");
            }
        } else {
            sb.append("No prior turns.\n");
        }
        sb.append("\n");

        Map<UUID, WorkspaceDocument> docMap = new LinkedHashMap<>();
        if (activeDocuments != null) {
            for (WorkspaceDocument doc : activeDocuments) {
                if (doc != null && doc.getDocumentId() != null) {
                    docMap.put(doc.getDocumentId(), doc);
                }
            }
        }

        // Tier 2: Pinned Document Pages
        sb.append("=== TIER 2: PINNED DOCUMENT PAGES (GROUNDING EXTRACTS) ===\n");
        if (pinnedPages == null || pinnedPages.isEmpty()) {
            sb.append("No specific document pages pinned for this query.\n");
        } else {
            for (WorkspaceDocumentPage page : pinnedPages) {
                WorkspaceDocument doc = docMap.get(page.getDocumentId());
                String fileName = doc != null ? doc.getFileName() : String.valueOf(page.getDocumentId());
                sb.append("--- PAGE EXTRACT (File: ").append(fileName)
                        .append(", DocID: ").append(page.getDocumentId())
                        .append(", Page: ").append(page.getPageNumber()).append(") ---\n");
                if (page.isIllegible() || ExtractedPage.SOURCE_ILLEGIBLE.equals(page.getExtractionSource())) {
                    sb.append("[ILLEGIBLE_PAGE_WARNING: Page ").append(page.getPageNumber())
                            .append(" of '").append(fileName)
                            .append("' was marked illegible during OCR; warn the advocate and do NOT guess unreadable details.]\n");
                }
                sb.append(page.getPageMarkdown()).append("\n\n");
            }
        }
        sb.append("\n");

        sb.append("=== USER QUESTION ===\n");
        sb.append(userQuestion).append("\n\n");
        sb.append("=== ASSISTANT ANSWER ===");

        return sb.toString();
    }
}
