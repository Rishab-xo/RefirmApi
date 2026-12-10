package com.app.refirm.workspace.service;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.workspace.controller.dto.FactProposalDTO;
import com.app.refirm.workspace.controller.dto.FactProposalResolutionResponse;
import com.app.refirm.workspace.controller.dto.ResolveFactProposalRequest;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.FactProvenance;
import com.app.refirm.workspace.domain.MatterMetadataSource;
import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceFactProposal;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceFactProposalRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

/**
 * Coordinates Two-Lane Reconciliation persistence, deduplicated Diff Inbox proposal generation,
 * and atomic proposal resolution under {@code FOR UPDATE} workspace locking.
 */
@Service
public class WorkspaceFactProposalService {

    private final FactReconcilerService factReconcilerService;
    private final WorkspaceFactProposalRepository proposalRepository;
    private final LegalWorkspaceRepository workspaceRepository;
    private final ObjectMapper objectMapper;

    public WorkspaceFactProposalService(
            FactReconcilerService factReconcilerService,
            WorkspaceFactProposalRepository proposalRepository,
            LegalWorkspaceRepository workspaceRepository,
            ObjectMapper objectMapper
    ) {
        this.factReconcilerService = factReconcilerService;
        this.proposalRepository = proposalRepository;
        this.workspaceRepository = workspaceRepository;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /**
     * Executes Two-Lane Reconciliation against a {@code FOR UPDATE}-locked {@link LegalWorkspace},
     * persists non-conflicting Lane 1 updates, fills non-MANUAL workspace metadata, and appends
     * deduplicated {@code PENDING} Diff Inbox proposals for conflicts or incremental list items.
     */
    @Transactional
    public FactReconcilerService.ReconciliationOutcome reconcileAndPersist(
            LegalWorkspace lockedWorkspace,
            ExtractedFacts incomingFacts,
            ExtractedFactsDTO incomingRuleFacts,
            FactReconcilerService.FactSourceContext sourceCtx
    ) {
        FactReconcilerService.ReconciliationOutcome outcome = factReconcilerService.reconcileWithProposals(
                lockedWorkspace.getFactLedger(),
                incomingFacts,
                incomingRuleFacts,
                sourceCtx
        );

        boolean wsChanged = false;
        if (outcome.ledgerMutated()) {
            lockedWorkspace.setFactLedger(outcome.updatedLedger());
            wsChanged = true;
        }

        CaseFactLedger activeLedger = outcome.updatedLedger();
        boolean domainLocked = activeLedger != null && activeLedger.isLocked("domain");
        if (!domainLocked
                && lockedWorkspace.getPrimaryDomain() == null
                && incomingFacts != null
                && incomingFacts.domain() != null
                && incomingFacts.domain() != LegalDomain.UNKNOWN) {
            lockedWorkspace.setPrimaryDomain(incomingFacts.domain());
            wsChanged = true;
        }

        if (autoFillMetadataFromExtraction(lockedWorkspace, incomingFacts)) {
            wsChanged = true;
        }

        if (wsChanged) {
            lockedWorkspace.setUpdatedAt(Instant.now());
            workspaceRepository.save(lockedWorkspace);
        }

        persistNewProposals(lockedWorkspace, outcome.proposals(), sourceCtx);
        return outcome;
    }

    @Transactional(readOnly = true)
    public List<FactProposalDTO> listProposals(UUID workspaceId, String clerkUserId, ProposalStatus status) {
        requireOwnedWorkspace(workspaceId, clerkUserId);
        List<WorkspaceFactProposal> entities = (status != null)
                ? proposalRepository.findByWorkspaceIdAndClerkUserIdAndStatusOrderByCreatedAtDesc(workspaceId, clerkUserId, status)
                : proposalRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId);
        return entities.stream().map(FactProposalDTO::from).toList();
    }

    @Transactional
    public FactProposalResolutionResponse resolveProposal(
            UUID workspaceId,
            UUID proposalId,
            String clerkUserId,
            ResolveFactProposalRequest request
    ) {
        if (request == null || request.action() == null || request.action().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Resolution action is required (ACCEPT, MERGE, IGNORE)");
        }
        String action = request.action().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ACCEPT", "MERGE", "IGNORE").contains(action)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported resolution action: " + request.action());
        }

        LegalWorkspace workspace = lockOwnedWorkspace(workspaceId, clerkUserId);
        WorkspaceFactProposal proposal = proposalRepository
                .findByProposalIdAndWorkspaceIdAndClerkUserId(proposalId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Proposal not found: " + proposalId));

        if (proposal.getStatus() != ProposalStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Proposal has already been resolved: " + proposal.getStatus());
        }

        Instant now = Instant.now();
        if ("IGNORE".equals(action)) {
            proposal.setStatus(ProposalStatus.IGNORED);
            proposal.setResolvedAt(now);
            WorkspaceFactProposal saved = proposalRepository.save(proposal);
            return new FactProposalResolutionResponse(FactProposalDTO.from(saved), workspace.getFactLedger());
        }

        CaseFactLedger currentLedger = workspace.getFactLedger() != null ? workspace.getFactLedger() : CaseFactLedger.empty();
        CaseFactLedger updatedLedger = applyProposalToLedger(currentLedger, proposal, request.shouldLockField());
        workspace.setFactLedger(updatedLedger);

        if ("domain".equalsIgnoreCase(proposal.getFieldKey())
                && updatedLedger.extractedFacts() != null
                && updatedLedger.extractedFacts().domain() != null) {
            workspace.setPrimaryDomain(updatedLedger.extractedFacts().domain());
        }
        if (workspace.getMetadataSource() != MatterMetadataSource.MANUAL) {
            syncWorkspaceMetadataFromProposal(workspace, proposal, updatedLedger.extractedFacts());
        }
        workspace.setUpdatedAt(now);
        workspaceRepository.save(workspace);

        proposal.setStatus("MERGE".equals(action) ? ProposalStatus.MERGED : ProposalStatus.ACCEPTED);
        proposal.setResolvedAt(now);
        WorkspaceFactProposal savedProposal = proposalRepository.save(proposal);

        return new FactProposalResolutionResponse(FactProposalDTO.from(savedProposal), updatedLedger);
    }

    private void persistNewProposals(
            LegalWorkspace workspace,
            List<FactReconcilerService.FactProposalDraft> drafts,
            FactReconcilerService.FactSourceContext sourceCtx
    ) {
        if (drafts == null || drafts.isEmpty()) {
            return;
        }
        UUID wsId = workspace.getWorkspaceId();
        String userId = workspace.getClerkUserId();
        FactReconcilerService.FactSourceContext ctx = sourceCtx != null ? sourceCtx : FactReconcilerService.FactSourceContext.empty();
        Set<String> batchSeenKeys = new HashSet<>();

        for (FactReconcilerService.FactProposalDraft draft : drafts) {
            String dedupKey = draft.fieldKey() + "|" + draft.normalizedFingerprint();
            if (!batchSeenKeys.add(dedupKey)) {
                continue;
            }
            if (proposalRepository.existsByWorkspaceIdAndFieldKeyAndNormalizedFingerprintAndStatus(
                    wsId, draft.fieldKey(), draft.normalizedFingerprint(), ProposalStatus.PENDING)) {
                continue;
            }

            WorkspaceFactProposal entity = new WorkspaceFactProposal();
            entity.setProposalId(UUID.randomUUID());
            entity.setWorkspaceId(wsId);
            entity.setClerkUserId(userId);
            entity.setSourceDocumentId(ctx.documentId());
            entity.setSourceFileName(ctx.fileName());
            entity.setSourcePage(draft.sourcePage());
            entity.setSourceExcerpt(draft.sourceExcerpt());
            entity.setFieldKey(draft.fieldKey());
            entity.setProposalType(draft.proposalType());
            entity.setCurrentValueJson(toJsonNode(draft.currentValue()));
            entity.setProposedValueJson(toJsonNode(draft.proposedValue()));
            entity.setNormalizedFingerprint(draft.normalizedFingerprint());
            entity.setStatus(ProposalStatus.PENDING);
            entity.setCreatedAt(Instant.now());
            proposalRepository.save(entity);
        }
    }

    private JsonNode toJsonNode(Object value) {
        return value != null ? objectMapper.valueToTree(value) : null;
    }

    private CaseFactLedger applyProposalToLedger(
            CaseFactLedger currentLedger,
            WorkspaceFactProposal proposal,
            boolean lockField
    ) {
        ExtractedFacts facts = currentLedger.extractedFacts();
        ExtractedFactsDTO ruleFacts = currentLedger.ruleEvaluationFacts();

        LegalDomain domain = facts != null ? facts.domain() : LegalDomain.UNKNOWN;
        PartyEntity claimant = facts != null ? facts.claimant() : null;
        PartyEntity payer = facts != null ? facts.paymentInstrumentHolder() : null;
        List<PartyEntity> oppositeParties = facts != null && facts.oppositeParties() != null
                ? new ArrayList<>(facts.oppositeParties()) : new ArrayList<>();
        List<String> anomalies = facts != null && facts.factualAnomalies() != null
                ? new ArrayList<>(facts.factualAnomalies()) : new ArrayList<>();
        Double loss = facts != null ? facts.estimatedFinancialLoss() : 0.0;
        List<ChronologyEvent> chronology = facts != null && facts.chronology() != null
                ? new ArrayList<>(facts.chronology()) : new ArrayList<>();
        List<String> firOrCaseNumbers = facts != null && facts.firOrCaseNumbers() != null
                ? new ArrayList<>(facts.firOrCaseNumbers()) : new ArrayList<>();
        String courtForum = facts != null ? facts.courtForum() : null;
        String firNumber = facts != null ? facts.firNumber() : null;
        String policeStation = facts != null ? facts.policeStation() : null;
        String cnrNumber = facts != null ? facts.cnrNumber() : null;

        com.app.refirm.rules.model.LegalDomain ruleDomain = ruleFacts != null ? ruleFacts.domain() : null;
        Long disputeAmount = ruleFacts != null ? ruleFacts.disputeAmount() : null;
        String location = ruleFacts != null ? ruleFacts.location() : null;
        String counterparty = ruleFacts != null ? ruleFacts.counterpartyType() : null;
        Integer propSize = ruleFacts != null ? ruleFacts.propertySizeSqMeters() : null;

        JsonNode proposedNode = proposal.getProposedValueJson();
        String key = proposal.getFieldKey();
        Set<String> locks = new LinkedHashSet<>();
        if (lockField) {
            locks.add(key);
        }

        switch (key) {
            case "domain" -> {
                String val = asText(proposedNode);
                if (val != null) {
                    domain = LegalDomain.fromStringSafe(val);
                    ruleDomain = com.app.refirm.rules.model.LegalDomain.fromStringSafe(val);
                }
            }
            case "claimant" -> claimant = convertParty(proposedNode, EntityRole.CONSUMER, RelationshipType.PRIMARY_CLAIMANT);
            case "paymentInstrumentHolder" -> {
                payer = convertParty(proposedNode, EntityRole.CONSUMER, RelationshipType.PAYMENT_INSTRUMENT_HOLDER);
                if (lockField) locks.add("paymentInstrumentHolder");
            }
            case "estimatedFinancialLoss", "disputeAmount" -> {
                if (proposedNode != null && proposedNode.isNumber()) {
                    loss = proposedNode.asDouble();
                    disputeAmount = Math.round(loss);
                } else if (proposedNode != null && proposedNode.isTextual()) {
                    loss = Double.parseDouble(proposedNode.asText().trim());
                    disputeAmount = Math.round(loss);
                }
                if (lockField) {
                    locks.add("estimatedFinancialLoss");
                    locks.add("disputeAmount");
                }
            }
            case "location" -> location = asText(proposedNode);
            case "courtForum" -> courtForum = asText(proposedNode);
            case "firNumber" -> firNumber = asText(proposedNode);
            case "policeStation" -> policeStation = asText(proposedNode);
            case "cnrNumber" -> cnrNumber = asText(proposedNode);
            case "propertySizeSqMeters" -> {
                if (proposedNode != null && proposedNode.isNumber()) {
                    propSize = proposedNode.asInt();
                }
            }
            case "oppositeParties" -> {
                PartyEntity newOpp = convertParty(proposedNode, EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY);
                if (newOpp != null && newOpp.name() != null && !newOpp.name().isBlank()) {
                    String norm = FactReconcilerService.normalizeKey(newOpp.name());
                    boolean exists = oppositeParties.stream()
                            .anyMatch(p -> p != null && FactReconcilerService.normalizeKey(p.name()).equals(norm));
                    if (!exists) {
                        oppositeParties.add(newOpp);
                    }
                    if (counterparty == null || counterparty.isBlank()) {
                        counterparty = oppositeParties.get(0).name();
                    }
                }
            }
            case "factualAnomalies" -> appendUniqueString(anomalies, asText(proposedNode));
            case "firOrCaseNumbers" -> appendUniqueString(firOrCaseNumbers, asText(proposedNode));
            case "chronology" -> {
                ChronologyEvent ev = objectMapper.convertValue(proposedNode, ChronologyEvent.class);
                if (ev != null && ev.event() != null && !ev.event().isBlank()) {
                    String fp = FactReconcilerService.chronologyFingerprint(ev);
                    boolean exists = chronology.stream()
                            .anyMatch(c -> FactReconcilerService.chronologyFingerprint(c).equals(fp));
                    if (!exists) {
                        chronology.add(ev);
                    }
                }
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported proposal fieldKey: " + key);
        }

        ExtractedFacts nextFacts = new ExtractedFacts(
                domain, claimant, payer, oppositeParties, anomalies, loss,
                chronology, firOrCaseNumbers, courtForum, firNumber, policeStation, cnrNumber
        );
        ExtractedFactsDTO nextRuleFacts = new ExtractedFactsDTO(ruleDomain, disputeAmount, location, counterparty, propSize);

        Map<String, FactProvenance> provUpdates = new LinkedHashMap<>();
        FactProvenance resolvedProv = new FactProvenance(
                proposal.getSourceDocumentId(),
                proposal.getSourceFileName(),
                proposal.getSourcePage(),
                proposal.getSourceExcerpt()
        );
        provUpdates.put(key, resolvedProv);
        if ("estimatedFinancialLoss".equals(key)) {
            provUpdates.put("disputeAmount", resolvedProv);
        }

        return factReconcilerService.applyLawyerOverride(
                currentLedger,
                nextFacts,
                nextRuleFacts,
                locks,
                provUpdates
        );
    }

    private PartyEntity convertParty(JsonNode node, EntityRole fallbackRole, RelationshipType fallbackRel) {
        if (node == null || node.isNull()) return null;
        if (node.isTextual()) {
            String name = node.asText().trim();
            return name.isEmpty() ? null : new PartyEntity(name, fallbackRole, fallbackRel, FinancialRole.NONE);
        }
        return objectMapper.convertValue(node, PartyEntity.class);
    }

    private void appendUniqueString(List<String> target, String candidate) {
        if (candidate == null || candidate.isBlank()) return;
        String norm = FactReconcilerService.normalizeKey(candidate);
        boolean exists = target.stream().anyMatch(s -> FactReconcilerService.normalizeKey(s).equals(norm));
        if (!exists) {
            target.add(candidate.trim());
        }
    }

    private String asText(JsonNode node) {
        if (node == null || node.isNull()) return null;
        String t = node.asText();
        return (t != null && !t.isBlank()) ? t.trim() : null;
    }

    private boolean autoFillMetadataFromExtraction(LegalWorkspace ws, ExtractedFacts facts) {
        if (facts == null || ws.getMetadataSource() == MatterMetadataSource.MANUAL) {
            return false;
        }
        boolean changed = false;
        if ((ws.getCnrNumber() == null || ws.getCnrNumber().isBlank()) && facts.cnrNumber() != null && !facts.cnrNumber().isBlank()) {
            ws.setCnrNumber(facts.cnrNumber().trim());
            changed = true;
        }
        if ((ws.getCourtName() == null || ws.getCourtName().isBlank()) && facts.courtForum() != null && !facts.courtForum().isBlank()) {
            ws.setCourtName(facts.courtForum().trim());
            changed = true;
        }
        if ((ws.getCaseNumber() == null || ws.getCaseNumber().isBlank())
                && facts.firOrCaseNumbers() != null && !facts.firOrCaseNumbers().isEmpty()) {
            ws.setCaseNumber(facts.firOrCaseNumbers().get(0));
            changed = true;
        }
        if (changed && ws.getMetadataSource() == null) {
            ws.setMetadataSource(MatterMetadataSource.PDF_EXTRACTED);
        }
        return changed;
    }

    private void syncWorkspaceMetadataFromProposal(LegalWorkspace ws, WorkspaceFactProposal proposal, ExtractedFacts updatedFacts) {
        if (updatedFacts == null) return;
        switch (proposal.getFieldKey()) {
            case "courtForum" -> ws.setCourtName(updatedFacts.courtForum());
            case "cnrNumber" -> ws.setCnrNumber(updatedFacts.cnrNumber());
            case "firOrCaseNumbers" -> {
                if ((ws.getCaseNumber() == null || ws.getCaseNumber().isBlank())
                        && updatedFacts.firOrCaseNumbers() != null && !updatedFacts.firOrCaseNumbers().isEmpty()) {
                    ws.setCaseNumber(updatedFacts.firOrCaseNumbers().get(0));
                }
            }
            default -> {}
        }
    }

    private LegalWorkspace lockOwnedWorkspace(UUID workspaceId, String clerkUserId) {
        Optional<LegalWorkspace> locked = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        return requireOwnedWorkspace(workspaceId, clerkUserId);
    }

    private LegalWorkspace requireOwnedWorkspace(UUID workspaceId, String clerkUserId) {
        return workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));
    }
}
