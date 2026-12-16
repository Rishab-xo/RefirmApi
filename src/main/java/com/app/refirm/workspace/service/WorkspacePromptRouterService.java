package com.app.refirm.workspace.service;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.service.ArgumentPrepService;
import com.app.refirm.templates.domain.TemplateRecommendation;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.entities.ConversationTurn;
import com.app.refirm.workspace.controller.dto.NextStepSuggestionCard;
import com.app.refirm.workspace.controller.dto.WorkspacePromptRequest;
import com.app.refirm.workspace.controller.dto.WorkspacePromptResponse;
import com.app.refirm.workspace.controller.dto.WorkspacePromptResponse.PromptCitationItem;
import com.app.refirm.workspace.controller.dto.WorkspacePromptResponse.PromptCreatedArtifactDTO;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.domain.PromptExecutionMode;
import com.app.refirm.workspace.domain.WorkspaceChatResponse;
import com.app.refirm.workspace.domain.WorkspaceMode;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/**
 * Core Prompt Router implementing View 1B (Wireframes 1A & 1B).
 * Executes safe routing across Triage, Query, Research, Arguments, and Review.
 * In AUTO mode, it NEVER automatically triggers a full 3,000-word Draft,
 * instead presenting 3 dynamic "What's next?" cards for lawyer consent.
 */
@Service
public class WorkspacePromptRouterService {

    private static final Logger log = LoggerFactory.getLogger(WorkspacePromptRouterService.class);

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceOrchestratorService orchestratorService;
    private final WorkspaceAssistantService assistantService;
    private final TemplateRecommendationService recommendationService;
    private final HybridTemplateDraftService draftService;
    private final ArgumentPrepService argumentPrepService;
    private final WorkspaceDocumentRepository documentRepository;
    private final TransactionOperations transactionOperations;

    @Autowired
    public WorkspacePromptRouterService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceOrchestratorService orchestratorService,
            @Autowired(required = false) WorkspaceAssistantService assistantService,
            @Autowired(required = false) TemplateRecommendationService recommendationService,
            @Autowired(required = false) HybridTemplateDraftService draftService,
            @Autowired(required = false) ArgumentPrepService argumentPrepService,
            @Autowired(required = false) WorkspaceDocumentRepository documentRepository,
            @Autowired(required = false) TransactionOperations transactionOperations
    ) {
        this.workspaceRepository = workspaceRepository;
        this.orchestratorService = orchestratorService;
        this.assistantService = assistantService;
        this.recommendationService = recommendationService;
        this.draftService = draftService;
        this.argumentPrepService = argumentPrepService;
        this.documentRepository = documentRepository;
        this.transactionOperations = transactionOperations;
    }

    public WorkspacePromptRouterService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceOrchestratorService orchestratorService,
            WorkspaceAssistantService assistantService,
            TemplateRecommendationService recommendationService,
            HybridTemplateDraftService draftService,
            ArgumentPrepService argumentPrepService,
            WorkspaceDocumentRepository documentRepository
    ) {
        this(workspaceRepository, orchestratorService, assistantService, recommendationService, draftService, argumentPrepService, documentRepository, null);
    }

    public WorkspacePromptRouterService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceOrchestratorService orchestratorService,
            WorkspaceAssistantService assistantService,
            TemplateRecommendationService recommendationService,
            HybridTemplateDraftService draftService,
            ArgumentPrepService argumentPrepService
    ) {
        this(workspaceRepository, orchestratorService, assistantService, recommendationService, draftService, argumentPrepService, null, null);
    }

    public WorkspacePromptResponse handlePrompt(
            UUID workspaceId,
            String clerkUserId,
            WorkspacePromptRequest request
    ) {
        LegalWorkspace workspace = resolveOrCreateWorkspace(workspaceId, clerkUserId, request);
        workspace = applyRequestWorkspaceOptions(workspace, request);

        String promptText = request != null && request.promptText() != null ? request.promptText().trim() : "";
        PromptExecutionMode mode = request != null && request.executionMode() != null
                ? request.executionMode()
                : PromptExecutionMode.AUTO;
        String locationHint = request != null ? request.locationHint() : "";

        boolean hasVaultDocs = documentRepository != null
                && documentRepository.countByWorkspaceIdAndDeletedAtIsNull(workspace.getWorkspaceId()) > 0;
        int wordCount = promptText.isBlank() ? 0 : promptText.split("\\s+").length;

        boolean isArgumentFollowUp = (mode == PromptExecutionMode.AUTO)
                && !isDocumentPrompt(promptText)
                && isRecentArgumentFollowUp(workspace);
        boolean isArchetype4Args = (mode == PromptExecutionMode.ARGUMENTS)
                || (mode == PromptExecutionMode.AUTO && (isArgumentPrompt(promptText) || isArgumentFollowUp));
        boolean isArchetype3Doc = (mode == PromptExecutionMode.REVIEW)
                || (hasVaultDocs && isDocumentPrompt(promptText));
        boolean isArchetype1Short = (mode == PromptExecutionMode.AUTO || mode == PromptExecutionMode.QUERY || mode == PromptExecutionMode.RESEARCH)
                && wordCount < 40
                && !isDisputeStory(promptText)
                && !isArchetype4Args
                && !isArchetype3Doc;
        boolean isArchetype2Dispute = !isArchetype4Args && !isArchetype3Doc && !isArchetype1Short && mode != PromptExecutionMode.DRAFT;

        RoutingOutcome outcome;
        if (mode == PromptExecutionMode.DRAFT) {
            outcome = handleDraftMode(workspace, clerkUserId);
        } else if (isArchetype4Args) {
            outcome = handleArgumentsMode(workspace, clerkUserId, promptText, locationHint);
            workspace = outcome.workspace();
        } else if (isArchetype3Doc || isArchetype1Short) {
            outcome = handleAssistantMode(workspace, clerkUserId, promptText);
        } else if (isArchetype2Dispute) {
            outcome = handleDisputeTriageMode(workspace, clerkUserId, promptText, locationHint);
            workspace = outcome.workspace();
        } else {
            outcome = new RoutingOutcome(workspace, "Prompt processed.", List.of(), null);
        }

        final UUID resolvedWorkspaceId = workspace.getWorkspaceId();
        final RoutingOutcome finalOutcome = outcome;
        workspace = executeInTransaction(() -> {
            LegalWorkspace fresh = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(resolvedWorkspaceId, clerkUserId)
                    .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + resolvedWorkspaceId));
            if (fresh.getPrimaryDomain() == null || fresh.getPrimaryDomain() == LegalDomain.UNKNOWN) {
                fresh.setPrimaryDomain(LegalDomain.CONSUMER);
            }
            appendConversationTurnsIfMissing(fresh, promptText, finalOutcome.answerMarkdown());
            fresh.setUpdatedAt(Instant.now());
            return workspaceRepository.save(fresh);
        });

        List<NextStepSuggestionCard> nextCards = buildNextStepCards(workspace);
        LegalDomain domain = workspace.getPrimaryDomain() != null ? workspace.getPrimaryDomain() : LegalDomain.CONSUMER;
        CaseFactLedger ledger = workspace.getFactLedger() != null ? workspace.getFactLedger() : CaseFactLedger.empty();

        return new WorkspacePromptResponse(
                workspace.getWorkspaceId(),
                workspace.getMode(),
                workspace.getPartyPerspective(),
                domain,
                outcome.answerMarkdown(),
                ledger,
                outcome.citations(),
                outcome.createdArtifact(),
                nextCards
        );
    }

    private LegalWorkspace resolveOrCreateWorkspace(UUID workspaceId, String clerkUserId, WorkspacePromptRequest request) {
        PartyPerspective perspective = request != null && request.partyPerspective() != null
                ? request.partyPerspective()
                : PartyPerspective.CLAIMANT_PETITIONER;
        if (workspaceId == null) {
            return orchestratorService.createQuickConsult(clerkUserId, perspective);
        }
        return workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseGet(() -> orchestratorService.createQuickConsult(clerkUserId, perspective));
    }

    private LegalWorkspace applyRequestWorkspaceOptions(LegalWorkspace workspace, WorkspacePromptRequest request) {
        if (request == null) {
            return workspace;
        }
        boolean dirty = false;
        if (request.temporary() != null && workspace.getMode() == WorkspaceMode.QUICK_CONSULT) {
            workspace.setTemporary(Boolean.TRUE.equals(request.temporary()));
            dirty = true;
        }
        if (request.partyPerspective() != null && request.partyPerspective() != workspace.getPartyPerspective()) {
            workspace.setPartyPerspective(request.partyPerspective());
            dirty = true;
        }
        return dirty ? workspaceRepository.save(workspace) : workspace;
    }

    private boolean isRecentArgumentFollowUp(LegalWorkspace workspace) {
        List<ConversationTurn> history = workspace.getChatHistory();
        if (history == null || history.isEmpty()) {
            return false;
        }
        int histSize = history.size();
        for (int i = histSize - 1; i >= Math.max(0, histSize - 2); i--) {
            ConversationTurn turn = history.get(i);
            if ("AI".equalsIgnoreCase(turn.getRole()) && turn.getMessage() != null) {
                String msg = turn.getMessage();
                if (msg.contains("Clarifications to Sharpen This Brief")
                        || msg.contains("ARGUMENT_SHEET")
                        || msg.contains("Courtroom Argument Sheet")) {
                    return true;
                }
            }
        }
        return false;
    }

    private RoutingOutcome handleDraftMode(LegalWorkspace workspace, String clerkUserId) {
        String templateId = resolveTopTemplate(workspace)
                .map(rec -> rec.template().templateId())
                .orElse("consumer_complaint_sec35_edaakhil");

        if (draftService == null) {
            return new RoutingOutcome(workspace, "Drafting service not initialized in current context.", List.of(), null);
        }
        try {
            WorkspaceDraft draft = draftService.initializeDraft(workspace.getWorkspaceId(), clerkUserId, templateId, Collections.emptyMap());
            PromptCreatedArtifactDTO createdArtifact = new PromptCreatedArtifactDTO("DRAFT", draft.getDraftId(), draft.getTitle(), draft.getVersion());
            String answerMarkdown = "### Courtroom Draft Initialized (v1)\n\n"
                    + "Initialized **" + draft.getTitle() + "** with 0 tokens using your verified case ledger facts.\n\n"
                    + "- **Draft Version:** v" + draft.getVersion() + "\n"
                    + "- **Locked AI Blocks:** " + draft.getLockedAiBlockKeys().size() + "\n"
                    + "- **Missing Particulars:** " + draft.getMissingParticularKeys().size() + "\n\n"
                    + "You can now edit particulars on the right sidebar or trigger AI block population.";
            return new RoutingOutcome(workspace, answerMarkdown, List.of(), createdArtifact);
        } catch (Exception ex) {
            log.warn("Draft initialization failed, falling back to triage answer: {}", ex.getMessage());
            return new RoutingOutcome(workspace, "Attempted to initialize draft, but encountered: " + ex.getMessage(), List.of(), null);
        }
    }

    private RoutingOutcome handleArgumentsMode(
            LegalWorkspace workspace,
            String clerkUserId,
            String promptText,
            String locationHint
    ) {
        boolean hasSubstantivePromptFacts = !promptText.isBlank() && (
                promptText.length() > 40
                        || isDisputeStory(promptText)
                        || promptText.matches("(?is).*\\b(20\\d\\d|default|rs\\.?|crores?|lakhs?|inr|dated?|cheque|invoice|section)\\b.*")
        );
        boolean isUntriaged = workspace.getLatestDraftingContext() == null
                || workspace.getFactLedger() == null
                || workspace.getFactLedger().extractedFacts() == null;

        if ((isUntriaged || hasSubstantivePromptFacts) && orchestratorService != null) {
            log.info("Workspace {}: Reconciling latest prompt facts into CaseFactLedger before argument synthesis", workspace.getWorkspaceId());
            try {
                workspace = orchestratorService.runStrategicTriageInWorkspace(
                        workspace.getWorkspaceId(), clerkUserId, promptText, locationHint
                );
            } catch (Exception ex) {
                log.warn("Fact reconciliation before argument synthesis encountered error: {}", ex.getMessage());
            }
        }

        if (argumentPrepService == null) {
            return new RoutingOutcome(workspace, "Courtroom argument service not available.", List.of(), null);
        }
        try {
            WorkspaceArgumentSheet sheet = argumentPrepService.generateArgumentSheet(
                    workspace.getWorkspaceId(), clerkUserId, workspace.getPartyPerspective(), promptText
            );
            PromptCreatedArtifactDTO createdArtifact = new PromptCreatedArtifactDTO(
                    "ARGUMENT_SHEET", sheet.getSheetId(), sheet.getTitle(), sheet.getVersion()
            );
            String answerMarkdown = (sheet.getRenderedMarkdown() != null && !sheet.getRenderedMarkdown().isBlank())
                    ? sheet.getRenderedMarkdown()
                    : "### Courtroom Argument Dossier Synthesized (v1)\n\n"
                    + "Synthesized end-to-end oral hearing argument sheet grounded in verified case facts.\n\n"
                    + "- **Perspective:** " + sheet.getPartyPerspective() + "\n"
                    + "- **60-Second Pitch:** Generated\n"
                    + "- **Framed Issues:** " + (sheet.getArgumentDossier() != null ? sheet.getArgumentDossier().framedIssues().size() : 0) + "\n"
                    + "- **Rebuttal Matrix:** " + (sheet.getArgumentDossier() != null ? sheet.getArgumentDossier().rebuttalMatrix().size() : 0) + " points\n";
            return new RoutingOutcome(workspace, answerMarkdown, List.of(), createdArtifact);
        } catch (Exception ex) {
            log.warn("Argument synthesis failed: {}", ex.getMessage());
            return new RoutingOutcome(workspace, "Argument preparation error: " + ex.getMessage(), List.of(), null);
        }
    }

    private RoutingOutcome handleAssistantMode(LegalWorkspace workspace, String clerkUserId, String promptText) {
        if (assistantService == null) {
            return new RoutingOutcome(workspace, "Assistant service not available.", List.of(), null);
        }
        try {
            return queryAssistant(workspace, clerkUserId, promptText);
        } catch (Exception ex) {
            log.warn("Assistant query failed: {}", ex.getMessage());
            return new RoutingOutcome(workspace, "Legal analysis: " + ex.getMessage(), List.of(), null);
        }
    }

    private RoutingOutcome handleDisputeTriageMode(
            LegalWorkspace workspace,
            String clerkUserId,
            String promptText,
            String locationHint
    ) {
        log.info("Workspace {}: Running full strategic triage pipeline for dispute narrative", workspace.getWorkspaceId());
        try {
            workspace = orchestratorService.runStrategicTriageInWorkspace(
                    workspace.getWorkspaceId(), clerkUserId, promptText, locationHint
            );
            String answerMarkdown = workspace.getLatestBriefMarkdown() != null && !workspace.getLatestBriefMarkdown().isBlank()
                    ? workspace.getLatestBriefMarkdown()
                    : "### Strategic Case Triage Complete\n\n"
                    + "Successfully extracted key factual entities, quantified legal claims, and mapped relevant statutory grounds into your Case Fact Ledger.";
            return new RoutingOutcome(workspace, answerMarkdown, List.of(), null);
        } catch (Exception ex) {
            log.error("Strategic triage failed, falling back to grounded assistant: {}", ex.getMessage(), ex);
            if (assistantService != null) {
                return queryAssistant(workspace, clerkUserId, promptText);
            }
            return new RoutingOutcome(workspace, "Case processing encountered an error: " + ex.getMessage(), List.of(), null);
        }
    }

    private RoutingOutcome queryAssistant(LegalWorkspace workspace, String clerkUserId, String promptText) {
        WorkspaceChatResponse chatResp = assistantService.askWorkspaceQuestion(workspace.getWorkspaceId(), clerkUserId, promptText);
        List<PromptCitationItem> citations = chatResp.citations() != null
                ? chatResp.citations().stream()
                .map(c -> new PromptCitationItem(c.documentId(), c.fileName(), c.pageNumber(), c.matchedTopic()))
                .toList()
                : List.of();
        return new RoutingOutcome(workspace, chatResp.answerMarkdown(), citations, null);
    }

    private Optional<TemplateRecommendation> resolveTopTemplate(LegalWorkspace workspace) {
        if (recommendationService == null) {
            return Optional.empty();
        }
        List<TemplateRecommendation> recs = recommendationService.recommendForWorkspace(workspace);
        return (recs == null || recs.isEmpty()) ? Optional.empty() : Optional.of(recs.get(0));
    }

    private void appendConversationTurnsIfMissing(LegalWorkspace workspace, String promptText, String answerMarkdown) {
        if (workspace.getChatHistory() == null) {
            workspace.setChatHistory(new ArrayList<>());
        }
        boolean turnAlreadyAdded = false;
        if (!workspace.getChatHistory().isEmpty()) {
            ConversationTurn lastTurn = workspace.getChatHistory().get(workspace.getChatHistory().size() - 1);
            if ("AI".equalsIgnoreCase(lastTurn.getRole()) && answerMarkdown != null && answerMarkdown.equals(lastTurn.getMessage())) {
                turnAlreadyAdded = true;
            }
        }
        if (!turnAlreadyAdded && !promptText.isBlank()) {
            workspace.getChatHistory().add(new ConversationTurn("USER", promptText, Instant.now()));
            workspace.getChatHistory().add(new ConversationTurn("AI", answerMarkdown, Instant.now()));
        }
    }

    private List<NextStepSuggestionCard> buildNextStepCards(LegalWorkspace workspace) {
        List<NextStepSuggestionCard> cards = new ArrayList<>();

        TemplateRecommendation topRec = resolveTopTemplate(workspace).orElse(null);
        String templateId = topRec != null ? topRec.template().templateId() : "consumer_complaint_sec35_edaakhil";
        String templateLabel = topRec != null ? topRec.template().title() + " (v1: Free)" : "Consumer Complaint Sec 35 (v1: Free)";

        cards.add(new NextStepSuggestionCard(
                "card-draft-1",
                "DRAFT",
                templateLabel,
                "INITIALIZE_TEMPLATE_DRAFT",
                templateId,
                null,
                "v1: Free"
        ));

        // Card 2: COURTROOM ARGUMENT Card
        cards.add(new NextStepSuggestionCard(
                "card-args-2",
                "ARGS",
                "Courtroom Argument Prep & Rebuttal Matrix",
                "OPEN_ARGUMENT_SHEET",
                null,
                null,
                "Oral Prep"
        ));

        // Card 3: FOLLOWUP PROMPT Card
        cards.add(new NextStepSuggestionCard(
                "card-research-3",
                "BOOK_RESEARCH",
                "Verify Statutory Grounds & Precedent Authorities",
                "RUN_FOLLOWUP_PROMPT",
                null,
                "Verify statutory grounds, limitation period, and verified precedents under " + (workspace.getPrimaryDomain() != null ? workspace.getPrimaryDomain() : "Consumer") + " law",
                "Instant"
        ));

        return cards;
    }

    private record RoutingOutcome(
            LegalWorkspace workspace,
            String answerMarkdown,
            List<PromptCitationItem> citations,
            PromptCreatedArtifactDTO createdArtifact
    ) {}

    private boolean isArgumentPrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) return false;
        return prompt.matches("(?is).*\\b(prepare|draft|give|frame|build|formulate|advance|present|structure|anticipate|counter|rebut)\\b.*\\b(arguments?|rebuttals?|submissions?|oral\\s+notes?|bench\\s+grill|bench\\s+questions?)\\b.*")
                || prompt.matches("(?is).*\\b(courtroom\\s+arguments?|argument\\s+sheet|rebuttal\\s+matrix|bench\\s+grill|bench\\s+questions?)\\b.*");
    }

    private boolean isDocumentPrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) return false;
        return prompt.matches("(?is).*\\b(document|doc|pdf|file|page|invoice|bill|receipt|annexure|agreement|contract|record|evidence|exhibit|review|clause|uploaded)\\b.*");
    }

    private boolean isDisputeStory(String prompt) {
        if (prompt == null || prompt.isBlank()) return false;
        String lower = prompt.toLowerCase();
        boolean hasCurrencyOrNumbers = lower.contains("₹")
                || lower.matches("(?is).*\\b(rs\\.?|rupees|inr|lakhs?|crores?)\\b.*");
        boolean hasDisputeVerbs = lower.matches("(?is).*\\b(purchased|bought|ordered|booked|delivered|defective|damaged|refused|denied|failed|delayed|refund|repudiated|negligence|cheated)\\b.*");
        boolean hasParties = lower.matches("(?is).*\\b(builder|dealer|seller|hospital|doctor|airline|bank|insurance|company|opposite party|complainant)\\b.*");
        return (hasCurrencyOrNumbers && hasDisputeVerbs) || (hasDisputeVerbs && hasParties);
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }
}

