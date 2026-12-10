package com.app.refirm.workspace.service;

import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateParticular;
import com.app.refirm.templates.domain.TemplateRecommendation;
import com.app.refirm.templates.domain.TemplateStage;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.workspace.controller.dto.CaseReadinessResponse;
import com.app.refirm.workspace.controller.dto.CaseReadinessResponse.MissingParticularItem;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.MatterOutputGoal;
import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceFactProposalRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Computes zero-token Matter Readiness across 0-doc and document-backed workspaces,
 * surfacing missing template particulars scoped to the target goal or template.
 */
@Service
public class CaseReadinessService {

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceFactProposalRepository proposalRepository;
    private final WorkspaceContextNoteRepository contextNoteRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final TemplateRecommendationService recommendationService;
    private final TemplateRegistryService templateRegistryService;
    private final TemplateFactResolver templateFactResolver;

    @Autowired
    public CaseReadinessService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            @Autowired(required = false) WorkspaceFactProposalRepository proposalRepository,
            @Autowired(required = false) WorkspaceContextNoteRepository contextNoteRepository,
            @Autowired(required = false) WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            TemplateRecommendationService recommendationService,
            TemplateRegistryService templateRegistryService,
            TemplateFactResolver templateFactResolver
    ) {
        this.workspaceRepository = workspaceRepository;
        this.documentRepository = documentRepository;
        this.proposalRepository = proposalRepository;
        this.contextNoteRepository = contextNoteRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.recommendationService = recommendationService;
        this.templateRegistryService = templateRegistryService;
        this.templateFactResolver = templateFactResolver;
    }

    @Transactional(readOnly = true)
    public CaseReadinessResponse evaluateReadiness(UUID workspaceId, String clerkUserId, String templateId) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        List<WorkspaceDocument> docs = documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId);
        int documentsCount = docs.size();
        int readyDocumentsCount = 0;
        int processingDocumentsCount = 0;
        for (WorkspaceDocument doc : docs) {
            IngestionStatus status = doc.getIngestionStatus();
            if (status == IngestionStatus.READY || status == IngestionStatus.READY_WITH_WARNINGS) {
                readyDocumentsCount++;
            } else if (status == IngestionStatus.PENDING || status == IngestionStatus.PROCESSING || status == IngestionStatus.UPLOADING) {
                processingDocumentsCount++;
            }
        }

        long pendingProposalsCount = proposalRepository != null
                ? proposalRepository.countByWorkspaceIdAndClerkUserIdAndStatus(workspaceId, clerkUserId, ProposalStatus.PENDING)
                : 0L;
        long contextNotesCount = contextNoteRepository != null
                ? contextNoteRepository.countByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                : 0L;
        long pinnedAuthoritiesCount = savedAuthorityRepository != null
                ? savedAuthorityRepository.countByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                : 0L;

        int confirmedFactsCount = countConfirmedFacts(workspace);

        TemplateStage preferredStage = mapGoalToStage(workspace.getOutputGoal());
        List<TemplateRecommendation> allRecs = recommendationService.recommendForWorkspace(workspace, preferredStage);
        List<TemplateRecommendation> top3 = allRecs.size() > 3 ? allRecs.subList(0, 3) : allRecs;

        TemplateManifest targetTemplate = null;
        if (templateId != null && !templateId.isBlank()) {
            targetTemplate = templateRegistryService.findTemplate(templateId.trim())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found: " + templateId));
        } else if (!top3.isEmpty()) {
            targetTemplate = top3.get(0).template();
        }

        TemplateFactResolver.ResolutionResult resolution = targetTemplate != null
                ? templateFactResolver.resolveParticularsWithWarnings(targetTemplate, workspace)
                : new TemplateFactResolver.ResolutionResult(Map.of(), List.of());

        List<MissingParticularItem> missingParticulars = computeMissingParticulars(targetTemplate, resolution.particulars());

        int score = computeReadinessScore(workspace, readyDocumentsCount, confirmedFactsCount, contextNotesCount, missingParticulars);
        String level = score >= 75 ? "READY" : (score >= 35 ? "PARTIAL" : "SPARSE");

        List<String> warnings = buildWarnings(
                workspace, documentsCount, processingDocumentsCount, pendingProposalsCount, missingParticulars, resolution.warnings()
        );

        return new CaseReadinessResponse(
                workspaceId,
                level,
                score,
                workspace.getEntryPath(),
                workspace.getOutputGoal(),
                documentsCount,
                readyDocumentsCount,
                processingDocumentsCount,
                confirmedFactsCount,
                pendingProposalsCount,
                contextNotesCount,
                pinnedAuthoritiesCount,
                top3,
                missingParticulars,
                warnings
        );
    }

    private List<MissingParticularItem> computeMissingParticulars(TemplateManifest manifest, Map<String, String> resolved) {
        if (manifest == null || manifest.particulars() == null || manifest.particulars().isEmpty()) {
            return List.of();
        }
        List<MissingParticularItem> missing = new ArrayList<>();
        for (TemplateParticular p : manifest.particulars()) {
            String val = resolved.get(p.key());
            if (val == null || val.isBlank()) {
                missing.add(new MissingParticularItem(
                        manifest.templateId(),
                        p.key(),
                        p.label(),
                        classifySectionGroup(p.key()),
                        p.required()
                ));
            }
        }
        return missing;
    }

    private String classifySectionGroup(String key) {
        if (key == null) return "BODY";
        String lower = key.toLowerCase();
        if (lower.contains("verification") || lower.contains("date") || lower.contains("place")) {
            return "VERIFICATION";
        }
        if (lower.contains("claimant") || lower.contains("respondent") || lower.contains("accused")
                || lower.contains("opposite") || lower.contains("court") || lower.contains("forum")) {
            return "LOCKED_LEDGER";
        }
        return "BODY";
    }

    private TemplateStage mapGoalToStage(MatterOutputGoal goal) {
        if (goal == null) return null;
        return switch (goal) {
            case NOTICE_REPLY -> TemplateStage.PRE_LITIGATION_NOTICE;
            case FRESH_FILING -> TemplateStage.ORIGINAL_FILING;
            case DEFENSE -> TemplateStage.DEFENSE_REPLY;
            case HEARING_PREP_ONLY, DOCUMENT_REVIEW -> null;
        };
    }

    private int countConfirmedFacts(LegalWorkspace workspace) {
        int count = 0;
        CaseFactLedger ledger = workspace.getFactLedger();
        if (ledger != null && ledger.extractedFacts() != null) {
            ExtractedFacts ef = ledger.extractedFacts();
            if (ef.domain() != null && ef.domain() != com.app.refirm.triage.domain.LegalDomain.UNKNOWN) count++;
            if (ef.claimant() != null && ef.claimant().name() != null && !ef.claimant().name().isBlank()) count++;
            if (ef.oppositeParties() != null && !ef.oppositeParties().isEmpty()) count++;
            if (ef.estimatedFinancialLoss() != null && ef.estimatedFinancialLoss() > 0.0) count++;
            if (ef.factualAnomalies() != null && !ef.factualAnomalies().isEmpty()) count++;
            if (ef.chronology() != null && !ef.chronology().isEmpty()) count++;
            if (ef.courtForum() != null && !ef.courtForum().isBlank()) count++;
            if (ef.firNumber() != null && !ef.firNumber().isBlank()) count++;
            if (ef.cnrNumber() != null && !ef.cnrNumber().isBlank()) count++;
        }
        if (workspace.getCourtName() != null && !workspace.getCourtName().isBlank()) count++;
        if (workspace.getCaseNumber() != null && !workspace.getCaseNumber().isBlank()) count++;
        if (workspace.getCnrNumber() != null && !workspace.getCnrNumber().isBlank()) count++;
        return count;
    }

    private int computeReadinessScore(
            LegalWorkspace workspace,
            int readyDocs,
            int confirmedFacts,
            long contextNotesCount,
            List<MissingParticularItem> missingParticulars
    ) {
        int score = 0;
        if (workspace.getPrimaryDomain() != null) score += 20;
        if (workspace.getClientName() != null && !workspace.getClientName().isBlank()) score += 10;
        score += Math.min(30, confirmedFacts * 6);
        score += Math.min(20, readyDocs * 10);
        if (contextNotesCount > 0) score += 10;
        long requiredMissing = missingParticulars.stream().filter(MissingParticularItem::required).count();
        if (requiredMissing == 0 && !missingParticulars.isEmpty()) {
            score += 10;
        } else {
            score = Math.max(0, score - (int) Math.min(15, requiredMissing * 3));
        }
        return Math.min(100, score);
    }

    private List<String> buildWarnings(
            LegalWorkspace workspace,
            int docsCount,
            int processingDocs,
            long pendingProposals,
            List<MissingParticularItem> missing,
            List<String> resolverWarnings
    ) {
        List<String> warnings = new ArrayList<>();
        if (resolverWarnings != null && !resolverWarnings.isEmpty()) {
            warnings.addAll(resolverWarnings);
        }
        if (workspace.getPrimaryDomain() == null) {
            warnings.add("Legal domain is not set yet; template recommendations use fallback scoring.");
        }
        if (docsCount == 0) {
            warnings.add("No case documents uploaded yet (0-doc readiness computed from workspace metadata & facts).");
        }
        if (processingDocs > 0) {
            warnings.add(processingDocs + " document(s) are currently processing; facts may update once indexing completes.");
        }
        if (pendingProposals > 0) {
            warnings.add(pendingProposals + " pending Diff Inbox proposal(s) require advocate review.");
        }
        long reqMissing = missing.stream().filter(MissingParticularItem::required).count();
        if (reqMissing > 0) {
            warnings.add(reqMissing + " required [FILL] particular(s) remain for the target template.");
        }
        return warnings;
    }
}
