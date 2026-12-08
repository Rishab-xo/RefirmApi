        package com.app.refirm.workspace.service;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.FactProvenance;
import com.app.refirm.workspace.domain.ProposalType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

/**
 * Deterministic service reconciling AI-extracted dispute facts against the canonical {@link CaseFactLedger}.
 * Supports both legacy 3-arg direct reconciliation and Pillar 2 Two-Lane Reconciliation (Auto-Fill + Diff Inbox).
 */
@Service
public class FactReconcilerService {

    private static final Logger log = LoggerFactory.getLogger(FactReconcilerService.class);

    public record FactSourceContext(
            UUID documentId,
            String fileName,
            Map<String, Integer> fieldSourcePages,
            Map<String, String> fieldExcerpts
    ) {
        public FactSourceContext {
            fieldSourcePages = fieldSourcePages != null ? fieldSourcePages : Map.of();
            fieldExcerpts = fieldExcerpts != null ? fieldExcerpts : Map.of();
        }

        public static FactSourceContext empty() {
            return new FactSourceContext(null, null, Map.of(), Map.of());
        }

        public Integer pageFor(String fieldKey, Integer overridePage) {
            Integer candidate = overridePage != null ? overridePage : (fieldKey != null ? fieldSourcePages.get(fieldKey) : null);
            return (candidate != null && candidate >= 1) ? candidate : null;
        }

        public FactProvenance provenanceFor(String fieldKey, Integer overridePage) {
            Integer page = pageFor(fieldKey, overridePage);
            String excerpt = fieldKey != null ? fieldExcerpts.get(fieldKey) : null;
            if (documentId == null && (fileName == null || fileName.isBlank()) && page == null && excerpt == null) {
                return null;
            }
            return new FactProvenance(documentId, fileName, page, excerpt);
        }
    }

    public record FactProposalDraft(
            String fieldKey,
            ProposalType proposalType,
            Object currentValue,
            Object proposedValue,
            String normalizedFingerprint,
            Integer sourcePage,
            String sourceExcerpt
    ) {}

    public record ReconciliationOutcome(
            CaseFactLedger updatedLedger,
            List<FactProposalDraft> proposals,
            boolean ledgerMutated
    ) {
        public ReconciliationOutcome {
            proposals = proposals != null ? List.copyOf(proposals) : List.of();
        }
    }

    /**
     * Legacy 3-argument reconciliation retained for backward-compatible unit tests and offline callers.
     */
    public CaseFactLedger reconcile(CaseFactLedger currentLedger, ExtractedFacts newFacts, ExtractedFactsDTO newRuleFacts) {
        if (currentLedger == null || (currentLedger.extractedFacts() == null && currentLedger.ruleEvaluationFacts() == null)) {
            log.info("Initializing CaseFactLedger v1 with fresh extraction");
            return new CaseFactLedger(
                    1,
                    newFacts,
                    newRuleFacts,
                    currentLedger != null && currentLedger.lawyerLockedFields() != null ? currentLedger.lawyerLockedFields() : Set.of(),
                    Instant.now(),
                    currentLedger != null && currentLedger.factProvenance() != null ? currentLedger.factProvenance() : Map.of()
            );
        }

        Set<String> locked = currentLedger.lawyerLockedFields() != null ? currentLedger.lawyerLockedFields() : Set.of();
        int nextVersion = currentLedger.version() + 1;

        ExtractedFacts mergedFacts = mergeExtractedFactsLegacy(currentLedger.extractedFacts(), newFacts, locked);
        ExtractedFactsDTO mergedRuleFacts = mergeRuleFactsLegacy(currentLedger.ruleEvaluationFacts(), newRuleFacts, locked);

        log.info("Reconciled CaseFactLedger from v{} -> v{} ({} locked fields preserved)",
                currentLedger.version(), nextVersion, locked.size());

        return new CaseFactLedger(
                nextVersion,
                mergedFacts,
                mergedRuleFacts,
                locked,
                Instant.now(),
                currentLedger.factProvenance()
        );
    }

    /**
     * Pillar 2 Two-Lane Reconciliation:
     * <ul>
     *   <li><b>Lane 1 (Auto-Fill):</b> Populates empty unlocked scalars or empty unlocked lists directly with provenance.</li>
     *   <li><b>Lane 2 (Diff Inbox):</b> Emits non-destructive proposals for scalar conflicts, locked conflicts, or new list entries.</li>
     * </ul>
     */
    public ReconciliationOutcome reconcileWithProposals(
            CaseFactLedger currentLedger,
            ExtractedFacts incomingFacts,
            ExtractedFactsDTO incomingRuleFacts,
            FactSourceContext sourceCtx
    ) {
        FactSourceContext ctx = sourceCtx != null ? sourceCtx : FactSourceContext.empty();
        Set<String> locked = (currentLedger != null && currentLedger.lawyerLockedFields() != null)
                ? currentLedger.lawyerLockedFields()
                : Set.of();

        ExtractedFacts stampedIncoming = stampDocumentOnIncomingChronology(incomingFacts, ctx);

        if (currentLedger == null || (currentLedger.extractedFacts() == null && currentLedger.ruleEvaluationFacts() == null)) {
            if (stampedIncoming == null && incomingRuleFacts == null) {
                CaseFactLedger safe = currentLedger != null ? currentLedger : CaseFactLedger.empty();
                return new ReconciliationOutcome(safe, List.of(), false);
            }
            Map<String, FactProvenance> initProv = new LinkedHashMap<>();
            if (currentLedger != null && currentLedger.factProvenance() != null) {
                initProv.putAll(currentLedger.factProvenance());
            }
            recordInitialProvenance(stampedIncoming, incomingRuleFacts, ctx, initProv);
            CaseFactLedger initialized = new CaseFactLedger(
                    1,
                    stampedIncoming,
                    incomingRuleFacts,
                    locked,
                    Instant.now(),
                    initProv
            );
            return new ReconciliationOutcome(initialized, List.of(), true);
        }

        ExtractedFacts curFacts = currentLedger.extractedFacts();
        ExtractedFactsDTO curRule = currentLedger.ruleEvaluationFacts();
        Map<String, FactProvenance> nextProv = new LinkedHashMap<>(
                currentLedger.factProvenance() != null ? currentLedger.factProvenance() : Map.of()
        );
        List<FactProposalDraft> proposals = new ArrayList<>();
        boolean mutated = false;

        // 1. Domain
        LegalDomain domain = curFacts != null ? curFacts.domain() : null;
        if (stampedIncoming != null && stampedIncoming.domain() != null && stampedIncoming.domain() != LegalDomain.UNKNOWN) {
            if (domain == null || domain == LegalDomain.UNKNOWN) {
                if (!isFieldLocked(locked, "domain")) {
                    domain = stampedIncoming.domain();
                    putProvenanceIfPresent(nextProv, "domain", ctx, null);
                    mutated = true;
                } else {
                    proposals.add(draft("domain", ProposalType.CONFLICT_LOCKED, domain, stampedIncoming.domain().name(),
                            "domain:" + normalizeKey(stampedIncoming.domain().name()), ctx, null));
                }
            } else if (domain != stampedIncoming.domain()) {
                proposals.add(draft("domain",
                        isFieldLocked(locked, "domain") ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                        domain.name(), stampedIncoming.domain().name(),
                        "domain:" + normalizeKey(stampedIncoming.domain().name()), ctx, null));
            }
        }

        // 2. Claimant scalar
        PartyEntity claimant = curFacts != null ? curFacts.claimant() : null;
        if (stampedIncoming != null && stampedIncoming.claimant() != null && !isBlank(stampedIncoming.claimant().name())) {
            String curName = claimant != null ? claimant.name() : null;
            if (isBlank(curName)) {
                if (!isFieldLocked(locked, "claimant")) {
                    claimant = stampedIncoming.claimant();
                    putProvenanceIfPresent(nextProv, "claimant", ctx, null);
                    mutated = true;
                } else {
                    proposals.add(draft("claimant", ProposalType.CONFLICT_LOCKED, claimant, stampedIncoming.claimant(),
                            "claimant:" + normalizeKey(stampedIncoming.claimant().name()), ctx, null));
                }
            } else if (!normalizeKey(curName).equals(normalizeKey(stampedIncoming.claimant().name()))) {
                proposals.add(draft("claimant",
                        isFieldLocked(locked, "claimant") ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                        claimant, stampedIncoming.claimant(),
                        "claimant:" + normalizeKey(stampedIncoming.claimant().name()), ctx, null));
            }
        }

        // 3. Payment Instrument Holder scalar
        PartyEntity payer = curFacts != null ? curFacts.paymentInstrumentHolder() : null;
        if (stampedIncoming != null && stampedIncoming.paymentInstrumentHolder() != null && !isBlank(stampedIncoming.paymentInstrumentHolder().name())) {
            String curName = payer != null ? payer.name() : null;
            if (isBlank(curName)) {
                if (!isFieldLocked(locked, "paymentInstrumentHolder") && !isFieldLocked(locked, "payment_instrument_holder")) {
                    payer = stampedIncoming.paymentInstrumentHolder();
                    putProvenanceIfPresent(nextProv, "paymentInstrumentHolder", ctx, null);
                    mutated = true;
                } else {
                    proposals.add(draft("paymentInstrumentHolder", ProposalType.CONFLICT_LOCKED, payer, stampedIncoming.paymentInstrumentHolder(),
                            "payer:" + normalizeKey(stampedIncoming.paymentInstrumentHolder().name()), ctx, null));
                }
            } else if (!normalizeKey(curName).equals(normalizeKey(stampedIncoming.paymentInstrumentHolder().name()))) {
                boolean pLocked = isFieldLocked(locked, "paymentInstrumentHolder") || isFieldLocked(locked, "payment_instrument_holder");
                proposals.add(draft("paymentInstrumentHolder",
                        pLocked ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                        payer, stampedIncoming.paymentInstrumentHolder(),
                        "payer:" + normalizeKey(stampedIncoming.paymentInstrumentHolder().name()), ctx, null));
            }
        }

        // 4. Financial loss / disputeAmount scalar (kept synced across ExtractedFacts & ExtractedFactsDTO)
        Double loss = curFacts != null ? curFacts.estimatedFinancialLoss() : null;
        Long ruleAmount = curRule != null ? curRule.disputeAmount() : null;
        Double incomingLoss = (stampedIncoming != null && stampedIncoming.estimatedFinancialLoss() != null && stampedIncoming.estimatedFinancialLoss() > 0.0)
                ? stampedIncoming.estimatedFinancialLoss()
                : (incomingRuleFacts != null && incomingRuleFacts.disputeAmount() != null && incomingRuleFacts.disputeAmount() > 0L
                        ? incomingRuleFacts.disputeAmount().doubleValue()
                        : null);
        if (incomingLoss != null && incomingLoss > 0.0) {
            boolean curHasLoss = (loss != null && loss > 0.0) || (ruleAmount != null && ruleAmount > 0L);
            boolean amountLocked = isFieldLocked(locked, "disputeAmount") || isFieldLocked(locked, "estimatedFinancialLoss");
            long incomingRounded = Math.round(incomingLoss);
            if (!curHasLoss) {
                if (!amountLocked) {
                    loss = incomingLoss;
                    ruleAmount = incomingRounded;
                    putProvenanceIfPresent(nextProv, "estimatedFinancialLoss", ctx, null);
                    putProvenanceIfPresent(nextProv, "disputeAmount", ctx, null);
                    mutated = true;
                } else {
                    proposals.add(draft("estimatedFinancialLoss", ProposalType.CONFLICT_LOCKED, loss, incomingLoss,
                            "loss:" + incomingRounded, ctx, null));
                }
            } else {
                long curRounded = (loss != null && loss > 0.0) ? Math.round(loss) : ruleAmount;
                if (curRounded != incomingRounded) {
                    proposals.add(draft("estimatedFinancialLoss",
                            amountLocked ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                            loss != null && loss > 0.0 ? loss : (double) curRounded,
                            incomingLoss,
                            "loss:" + incomingRounded, ctx, null));
                }
            }
        }

        // 5. Location scalar (ruleFacts)
        String location = curRule != null ? curRule.location() : null;
        String incomingLocation = incomingRuleFacts != null ? incomingRuleFacts.location() : null;
        if (!isBlank(incomingLocation)) {
            if (isBlank(location)) {
                if (!isFieldLocked(locked, "location")) {
                    location = incomingLocation.trim();
                    putProvenanceIfPresent(nextProv, "location", ctx, null);
                    mutated = true;
                } else {
                    proposals.add(draft("location", ProposalType.CONFLICT_LOCKED, location, incomingLocation.trim(),
                            "location:" + normalizeKey(incomingLocation), ctx, null));
                }
            } else if (!normalizeKey(location).equals(normalizeKey(incomingLocation))) {
                proposals.add(draft("location",
                        isFieldLocked(locked, "location") ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                        location, incomingLocation.trim(),
                        "location:" + normalizeKey(incomingLocation), ctx, null));
            }
        }

        // 6. Procedural Scalars: courtForum, firNumber, policeStation, cnrNumber
        ScalarStringResult courtRes = reconcileScalarString("courtForum", curFacts != null ? curFacts.courtForum() : null,
                stampedIncoming != null ? stampedIncoming.courtForum() : null, locked, ctx, nextProv, proposals);
        if (courtRes.mutated()) mutated = true;

        ScalarStringResult firRes = reconcileScalarString("firNumber", curFacts != null ? curFacts.firNumber() : null,
                stampedIncoming != null ? stampedIncoming.firNumber() : null, locked, ctx, nextProv, proposals);
        if (firRes.mutated()) mutated = true;

        ScalarStringResult psRes = reconcileScalarString("policeStation", curFacts != null ? curFacts.policeStation() : null,
                stampedIncoming != null ? stampedIncoming.policeStation() : null, locked, ctx, nextProv, proposals);
        if (psRes.mutated()) mutated = true;

        ScalarStringResult cnrRes = reconcileScalarString("cnrNumber", curFacts != null ? curFacts.cnrNumber() : null,
                stampedIncoming != null ? stampedIncoming.cnrNumber() : null, locked, ctx, nextProv, proposals);
        if (cnrRes.mutated()) mutated = true;

        // 7. Property size (ruleFacts)
        Integer propSize = curRule != null ? curRule.propertySizeSqMeters() : null;
        if (incomingRuleFacts != null && incomingRuleFacts.propertySizeSqMeters() != null) {
            if (propSize == null) {
                if (!isFieldLocked(locked, "propertySizeSqMeters")) {
                    propSize = incomingRuleFacts.propertySizeSqMeters();
                    mutated = true;
                }
            } else if (!Objects.equals(propSize, incomingRuleFacts.propertySizeSqMeters())) {
                proposals.add(draft("propertySizeSqMeters",
                        isFieldLocked(locked, "propertySizeSqMeters") ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                        propSize, incomingRuleFacts.propertySizeSqMeters(),
                        "propSize:" + incomingRuleFacts.propertySizeSqMeters(), ctx, null));
            }
        }

        // 8. List fields (Lane 1 if empty & unlocked; Lane 2 ADD_LIST_ITEM / CONFLICT_LOCKED for genuinely new items)
        List<PartyEntity> oppositeParties = curFacts != null && curFacts.oppositeParties() != null ? curFacts.oppositeParties() : List.of();
        String counterpartyType = curRule != null ? curRule.counterpartyType() : null;
        List<PartyEntity> incOpp = stampedIncoming != null && stampedIncoming.oppositeParties() != null ? stampedIncoming.oppositeParties() : List.of();
        if (!incOpp.isEmpty()) {
            boolean oppLocked = isFieldLocked(locked, "oppositeParties") || isFieldLocked(locked, "opposite_parties");
            if (oppositeParties.isEmpty()) {
                if (!oppLocked) {
                    oppositeParties = List.copyOf(incOpp);
                    if (isBlank(counterpartyType)) {
                        counterpartyType = oppositeParties.get(0).name();
                    }
                    putProvenanceIfPresent(nextProv, "oppositeParties", ctx, null);
                    mutated = true;
                } else {
                    for (PartyEntity p : incOpp) {
                        if (p != null && !isBlank(p.name())) {
                            proposals.add(draft("oppositeParties", ProposalType.CONFLICT_LOCKED, oppositeParties, p,
                                    "opp:" + normalizeKey(p.name()), ctx, null));
                        }
                    }
                }
            } else {
                Set<String> existingNorm = new HashSet<>();
                for (PartyEntity existing : oppositeParties) {
                    if (existing != null && !isBlank(existing.name())) {
                        existingNorm.add(normalizeKey(existing.name()));
                    }
                }
                for (PartyEntity p : incOpp) {
                    if (p == null || isBlank(p.name())) continue;
                    String fp = normalizeKey(p.name());
                    if (!existingNorm.contains(fp)) {
                        proposals.add(draft("oppositeParties",
                                oppLocked ? ProposalType.CONFLICT_LOCKED : ProposalType.ADD_LIST_ITEM,
                                null, p, "opp:" + fp, ctx, null));
                    }
                }
            }
        }
        if (isBlank(counterpartyType) && incomingRuleFacts != null && !isBlank(incomingRuleFacts.counterpartyType())) {
            if (!isFieldLocked(locked, "counterpartyType") && !isFieldLocked(locked, "oppositeParties")) {
                counterpartyType = incomingRuleFacts.counterpartyType().trim();
                mutated = true;
            }
        }

        List<String> anomalies = curFacts != null && curFacts.factualAnomalies() != null ? curFacts.factualAnomalies() : List.of();
        List<String> incAnom = stampedIncoming != null && stampedIncoming.factualAnomalies() != null ? stampedIncoming.factualAnomalies() : List.of();
        ListResult<String> anomRes = reconcileStringList("factualAnomalies", anomalies, incAnom, locked, ctx, nextProv, proposals);
        if (anomRes.mutated()) mutated = true;

        List<ChronologyEvent> chronology = curFacts != null && curFacts.chronology() != null ? curFacts.chronology() : List.of();
        List<ChronologyEvent> incChron = stampedIncoming != null && stampedIncoming.chronology() != null ? stampedIncoming.chronology() : List.of();
        ChronologyResult chronRes = reconcileChronology(chronology, incChron, locked, ctx, nextProv, proposals);
        if (chronRes.mutated()) mutated = true;

        List<String> firCases = curFacts != null && curFacts.firOrCaseNumbers() != null ? curFacts.firOrCaseNumbers() : List.of();
        List<String> incFirCases = stampedIncoming != null && stampedIncoming.firOrCaseNumbers() != null ? stampedIncoming.firOrCaseNumbers() : List.of();
        ListResult<String> firCasesRes = reconcileStringList("firOrCaseNumbers", firCases, incFirCases, locked, ctx, nextProv, proposals);
        if (firCasesRes.mutated()) mutated = true;

        if (!mutated) {
            return new ReconciliationOutcome(currentLedger, proposals, false);
        }

        com.app.refirm.rules.model.LegalDomain ruleDomain = curRule != null ? curRule.domain() : null;
        if ((ruleDomain == null || ruleDomain == com.app.refirm.rules.model.LegalDomain.UNKNOWN)
                && incomingRuleFacts != null && incomingRuleFacts.domain() != null
                && incomingRuleFacts.domain() != com.app.refirm.rules.model.LegalDomain.UNKNOWN
                && !isFieldLocked(locked, "domain")) {
            ruleDomain = incomingRuleFacts.domain();
        }

        ExtractedFacts mergedFacts = new ExtractedFacts(
                domain,
                claimant,
                payer,
                oppositeParties,
                anomRes.items(),
                loss,
                chronRes.items(),
                firCasesRes.items(),
                courtRes.value(),
                firRes.value(),
                psRes.value(),
                cnrRes.value()
        );
        ExtractedFactsDTO mergedRule = new ExtractedFactsDTO(
                ruleDomain,
                ruleAmount,
                location,
                counterpartyType,
                propSize
        );
        CaseFactLedger nextLedger = new CaseFactLedger(
                currentLedger.version() + 1,
                mergedFacts,
                mergedRule,
                locked,
                Instant.now(),
                nextProv
        );
        return new ReconciliationOutcome(nextLedger, proposals, true);
    }

    /**
     * Applies manual lawyer fact corrections and locks the specified fields against future AI overwrite.
     */
    public CaseFactLedger applyLawyerOverride(
            CaseFactLedger currentLedger,
            ExtractedFacts updatedFacts,
            ExtractedFactsDTO updatedRuleFacts,
            Set<String> fieldsToLock
    ) {
        return applyLawyerOverride(currentLedger, updatedFacts, updatedRuleFacts, fieldsToLock, null);
    }

    public CaseFactLedger applyLawyerOverride(
            CaseFactLedger currentLedger,
            ExtractedFacts updatedFacts,
            ExtractedFactsDTO updatedRuleFacts,
            Set<String> fieldsToLock,
            Map<String, FactProvenance> updatedProvenance
    ) {
        Set<String> mergedLocks = new HashSet<>();
        if (currentLedger != null && currentLedger.lawyerLockedFields() != null) {
            mergedLocks.addAll(currentLedger.lawyerLockedFields());
        }
        if (fieldsToLock != null) {
            mergedLocks.addAll(fieldsToLock);
        }

        Map<String, FactProvenance> nextProv = new LinkedHashMap<>();
        if (currentLedger != null && currentLedger.factProvenance() != null) {
            nextProv.putAll(currentLedger.factProvenance());
        }
        if (updatedProvenance != null) {
            nextProv.putAll(updatedProvenance);
        }

        int nextVersion = (currentLedger != null ? currentLedger.version() : 0) + 1;
        log.info("Lawyer override applied. Ledger incremented to v{} with {} locked fields",
                nextVersion, mergedLocks.size());

        return new CaseFactLedger(
                nextVersion,
                updatedFacts,
                updatedRuleFacts,
                Set.copyOf(mergedLocks),
                Instant.now(),
                nextProv
        );
    }

    public static String normalizeKey(String raw) {
        if (raw == null) {
            return "";
        }
        String nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
                .trim()
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[.,;:!?\\-]+$", "")
                .trim();
        return nfc;
    }

    private ExtractedFacts stampDocumentOnIncomingChronology(ExtractedFacts incoming, FactSourceContext ctx) {
        if (incoming == null || incoming.chronology() == null || incoming.chronology().isEmpty()) {
            return incoming;
        }
        if (ctx.documentId() == null && isBlank(ctx.fileName())) {
            return incoming;
        }
        List<ChronologyEvent> stamped = new ArrayList<>(incoming.chronology().size());
        for (ChronologyEvent ev : incoming.chronology()) {
            if (ev == null) continue;
            UUID docId = ev.sourceDocumentId() != null ? ev.sourceDocumentId() : ctx.documentId();
            String fName = !isBlank(ev.sourceFileName()) ? ev.sourceFileName() : ctx.fileName();
            Integer page = ev.sourcePage();
            stamped.add(new ChronologyEvent(ev.date(), ev.event(), docId, fName, page));
        }
        return new ExtractedFacts(
                incoming.domain(),
                incoming.claimant(),
                incoming.paymentInstrumentHolder(),
                incoming.oppositeParties(),
                incoming.factualAnomalies(),
                incoming.estimatedFinancialLoss(),
                stamped,
                incoming.firOrCaseNumbers(),
                incoming.courtForum(),
                incoming.firNumber(),
                incoming.policeStation(),
                incoming.cnrNumber()
        );
    }

    private void recordInitialProvenance(
            ExtractedFacts facts,
            ExtractedFactsDTO ruleFacts,
            FactSourceContext ctx,
            Map<String, FactProvenance> target
    ) {
        if (facts != null) {
            if (facts.domain() != null && facts.domain() != LegalDomain.UNKNOWN) putProvenanceIfPresent(target, "domain", ctx, null);
            if (facts.claimant() != null && !isBlank(facts.claimant().name())) putProvenanceIfPresent(target, "claimant", ctx, null);
            if (facts.paymentInstrumentHolder() != null && !isBlank(facts.paymentInstrumentHolder().name())) putProvenanceIfPresent(target, "paymentInstrumentHolder", ctx, null);
            if (!facts.oppositeParties().isEmpty()) putProvenanceIfPresent(target, "oppositeParties", ctx, null);
            if (!facts.factualAnomalies().isEmpty()) putProvenanceIfPresent(target, "factualAnomalies", ctx, null);
            if (facts.estimatedFinancialLoss() != null && facts.estimatedFinancialLoss() > 0.0) {
                putProvenanceIfPresent(target, "estimatedFinancialLoss", ctx, null);
                putProvenanceIfPresent(target, "disputeAmount", ctx, null);
            }
            if (!facts.chronology().isEmpty()) {
                Integer cPage = facts.chronology().stream().map(ChronologyEvent::sourcePage).filter(Objects::nonNull).findFirst().orElse(null);
                putProvenanceIfPresent(target, "chronology", ctx, cPage);
            }
            if (!facts.firOrCaseNumbers().isEmpty()) putProvenanceIfPresent(target, "firOrCaseNumbers", ctx, null);
            if (!isBlank(facts.courtForum())) putProvenanceIfPresent(target, "courtForum", ctx, null);
            if (!isBlank(facts.firNumber())) putProvenanceIfPresent(target, "firNumber", ctx, null);
            if (!isBlank(facts.policeStation())) putProvenanceIfPresent(target, "policeStation", ctx, null);
            if (!isBlank(facts.cnrNumber())) putProvenanceIfPresent(target, "cnrNumber", ctx, null);
        }
        if (ruleFacts != null && !isBlank(ruleFacts.location())) {
            putProvenanceIfPresent(target, "location", ctx, null);
        }
    }

    private ScalarStringResult reconcileScalarString(
            String fieldKey,
            String currentVal,
            String incomingVal,
            Set<String> locked,
            FactSourceContext ctx,
            Map<String, FactProvenance> nextProv,
            List<FactProposalDraft> proposals
    ) {
        if (isBlank(incomingVal)) {
            return new ScalarStringResult(currentVal, false);
        }
        String trimmedIncoming = incomingVal.trim();
        if (isBlank(currentVal)) {
            if (!isFieldLocked(locked, fieldKey)) {
                putProvenanceIfPresent(nextProv, fieldKey, ctx, null);
                return new ScalarStringResult(trimmedIncoming, true);
            }
            proposals.add(draft(fieldKey, ProposalType.CONFLICT_LOCKED, currentVal, trimmedIncoming,
                    fieldKey + ":" + normalizeKey(trimmedIncoming), ctx, null));
            return new ScalarStringResult(currentVal, false);
        }
        if (!normalizeKey(currentVal).equals(normalizeKey(trimmedIncoming))) {
            proposals.add(draft(fieldKey,
                    isFieldLocked(locked, fieldKey) ? ProposalType.CONFLICT_LOCKED : ProposalType.CONFLICT_SCALAR,
                    currentVal, trimmedIncoming,
                    fieldKey + ":" + normalizeKey(trimmedIncoming), ctx, null));
        }
        return new ScalarStringResult(currentVal, false);
    }

    private ListResult<String> reconcileStringList(
            String fieldKey,
            List<String> currentList,
            List<String> incomingList,
            Set<String> locked,
            FactSourceContext ctx,
            Map<String, FactProvenance> nextProv,
            List<FactProposalDraft> proposals
    ) {
        if (incomingList == null || incomingList.isEmpty()) {
            return new ListResult<>(currentList, false);
        }
        List<String> cleanIncoming = new ArrayList<>();
        Set<String> seenIncoming = new HashSet<>();
        for (String s : incomingList) {
            if (isBlank(s)) continue;
            String norm = normalizeKey(s);
            if (seenIncoming.add(norm)) {
                cleanIncoming.add(s.trim());
            }
        }
        if (cleanIncoming.isEmpty()) {
            return new ListResult<>(currentList, false);
        }

        boolean isLocked = isFieldLocked(locked, fieldKey);
        if (currentList == null || currentList.isEmpty()) {
            if (!isLocked) {
                putProvenanceIfPresent(nextProv, fieldKey, ctx, null);
                return new ListResult<>(List.copyOf(cleanIncoming), true);
            }
            for (String item : cleanIncoming) {
                proposals.add(draft(fieldKey, ProposalType.CONFLICT_LOCKED, currentList, item,
                        fieldKey + ":" + normalizeKey(item), ctx, null));
            }
            return new ListResult<>(List.of(), false);
        }

        Set<String> existingNorm = new HashSet<>();
        for (String cur : currentList) {
            if (!isBlank(cur)) existingNorm.add(normalizeKey(cur));
        }
        for (String item : cleanIncoming) {
            String norm = normalizeKey(item);
            if (!existingNorm.contains(norm)) {
                proposals.add(draft(fieldKey,
                        isLocked ? ProposalType.CONFLICT_LOCKED : ProposalType.ADD_LIST_ITEM,
                        null, item, fieldKey + ":" + norm, ctx, null));
            }
        }
        return new ListResult<>(currentList, false);
    }

    private ChronologyResult reconcileChronology(
            List<ChronologyEvent> currentList,
            List<ChronologyEvent> incomingList,
            Set<String> locked,
            FactSourceContext ctx,
            Map<String, FactProvenance> nextProv,
            List<FactProposalDraft> proposals
    ) {
        if (incomingList == null || incomingList.isEmpty()) {
            return new ChronologyResult(currentList, false);
        }
        List<ChronologyEvent> cleanIncoming = new ArrayList<>();
        Set<String> seenIncoming = new HashSet<>();
        for (ChronologyEvent ev : incomingList) {
            if (ev == null || isBlank(ev.event())) continue;
            String norm = chronologyFingerprint(ev);
            if (seenIncoming.add(norm)) {
                cleanIncoming.add(ev);
            }
        }
        if (cleanIncoming.isEmpty()) {
            return new ChronologyResult(currentList, false);
        }

        boolean isLocked = isFieldLocked(locked, "chronology");
        if (currentList == null || currentList.isEmpty()) {
            if (!isLocked) {
                Integer page = cleanIncoming.stream().map(ChronologyEvent::sourcePage).filter(Objects::nonNull).findFirst().orElse(null);
                putProvenanceIfPresent(nextProv, "chronology", ctx, page);
                return new ChronologyResult(List.copyOf(cleanIncoming), true);
            }
            for (ChronologyEvent ev : cleanIncoming) {
                proposals.add(draft("chronology", ProposalType.CONFLICT_LOCKED, currentList, ev,
                        "chron:" + chronologyFingerprint(ev), ctx, ev.sourcePage()));
            }
            return new ChronologyResult(List.of(), false);
        }

        Set<String> existingNorm = new HashSet<>();
        for (ChronologyEvent cur : currentList) {
            if (cur != null && !isBlank(cur.event())) {
                existingNorm.add(chronologyFingerprint(cur));
            }
        }
        for (ChronologyEvent ev : cleanIncoming) {
            String norm = chronologyFingerprint(ev);
            if (!existingNorm.contains(norm)) {
                proposals.add(draft("chronology",
                        isLocked ? ProposalType.CONFLICT_LOCKED : ProposalType.ADD_LIST_ITEM,
                        null, ev, "chron:" + norm, ctx, ev.sourcePage()));
            }
        }
        return new ChronologyResult(currentList, false);
    }

    public static String chronologyFingerprint(ChronologyEvent ev) {
        if (ev == null) return "";
        return normalizeKey(ev.date()) + "|" + normalizeKey(ev.event());
    }

    private FactProposalDraft draft(
            String fieldKey,
            ProposalType type,
            Object currentVal,
            Object proposedVal,
            String rawFingerprint,
            FactSourceContext ctx,
            Integer overridePage
    ) {
        String fp = rawFingerprint != null && rawFingerprint.length() > 250
                ? rawFingerprint.substring(0, 250)
                : rawFingerprint;
        Integer page = ctx.pageFor(fieldKey, overridePage);
        String excerpt = ctx.fieldExcerpts().get(fieldKey);
        return new FactProposalDraft(fieldKey, type, currentVal, proposedVal, fp, page, excerpt);
    }

    private void putProvenanceIfPresent(Map<String, FactProvenance> target, String key, FactSourceContext ctx, Integer overridePage) {
        FactProvenance prov = ctx.provenanceFor(key, overridePage);
        if (prov != null) {
            target.put(key, prov);
        }
    }

    private ExtractedFacts mergeExtractedFactsLegacy(ExtractedFacts current, ExtractedFacts incoming, Set<String> locked) {
        if (incoming == null) return current;
        if (current == null) return incoming;

        LegalDomain domain = isFieldLocked(locked, "domain")
                ? current.domain()
                : (incoming.domain() != null && incoming.domain() != LegalDomain.UNKNOWN ? incoming.domain() : current.domain());

        PartyEntity claimant = isFieldLocked(locked, "claimant")
                ? current.claimant()
                : (incoming.claimant() != null ? incoming.claimant() : current.claimant());

        PartyEntity payer = isFieldLocked(locked, "paymentInstrumentHolder") || isFieldLocked(locked, "payment_instrument_holder")
                ? current.paymentInstrumentHolder()
                : (incoming.paymentInstrumentHolder() != null ? incoming.paymentInstrumentHolder() : current.paymentInstrumentHolder());

        List<PartyEntity> oppositeParties = isFieldLocked(locked, "oppositeParties") || isFieldLocked(locked, "opposite_parties")
                ? current.oppositeParties()
                : (incoming.oppositeParties() != null && !incoming.oppositeParties().isEmpty() ? incoming.oppositeParties() : current.oppositeParties());

        List<String> anomalies = isFieldLocked(locked, "factualAnomalies")
                ? current.factualAnomalies()
                : (incoming.factualAnomalies() != null && !incoming.factualAnomalies().isEmpty() ? incoming.factualAnomalies() : current.factualAnomalies());

        Double loss = isFieldLocked(locked, "disputeAmount") || isFieldLocked(locked, "estimatedFinancialLoss")
                ? current.estimatedFinancialLoss()
                : (incoming.estimatedFinancialLoss() != null && incoming.estimatedFinancialLoss() > 0.0 ? incoming.estimatedFinancialLoss() : current.estimatedFinancialLoss());

        List<ChronologyEvent> chronology = isFieldLocked(locked, "chronology")
                ? current.chronology()
                : (incoming.chronology() != null && !incoming.chronology().isEmpty() ? incoming.chronology() : current.chronology());

        List<String> firOrCaseNumbers = isFieldLocked(locked, "firOrCaseNumbers")
                ? current.firOrCaseNumbers()
                : (incoming.firOrCaseNumbers() != null && !incoming.firOrCaseNumbers().isEmpty() ? incoming.firOrCaseNumbers() : current.firOrCaseNumbers());

        String courtForum = isFieldLocked(locked, "courtForum")
                ? current.courtForum()
                : (!isBlank(incoming.courtForum()) ? incoming.courtForum() : current.courtForum());

        String firNumber = isFieldLocked(locked, "firNumber")
                ? current.firNumber()
                : (!isBlank(incoming.firNumber()) ? incoming.firNumber() : current.firNumber());

        String policeStation = isFieldLocked(locked, "policeStation")
                ? current.policeStation()
                : (!isBlank(incoming.policeStation()) ? incoming.policeStation() : current.policeStation());

        String cnrNumber = isFieldLocked(locked, "cnrNumber")
                ? current.cnrNumber()
                : (!isBlank(incoming.cnrNumber()) ? incoming.cnrNumber() : current.cnrNumber());

        return new ExtractedFacts(domain, claimant, payer, oppositeParties, anomalies, loss,
                chronology, firOrCaseNumbers, courtForum, firNumber, policeStation, cnrNumber);
    }

    private ExtractedFactsDTO mergeRuleFactsLegacy(ExtractedFactsDTO current, ExtractedFactsDTO incoming, Set<String> locked) {
        if (incoming == null) return current;
        if (current == null) return incoming;

        com.app.refirm.rules.model.LegalDomain domain = isFieldLocked(locked, "domain")
                ? current.domain()
                : (incoming.domain() != null && incoming.domain() != com.app.refirm.rules.model.LegalDomain.UNKNOWN ? incoming.domain() : current.domain());

        Long amount = isFieldLocked(locked, "disputeAmount") || isFieldLocked(locked, "estimatedFinancialLoss")
                ? current.disputeAmount()
                : (incoming.disputeAmount() != null ? incoming.disputeAmount() : current.disputeAmount());

        String location = isFieldLocked(locked, "location")
                ? current.location()
                : (incoming.location() != null && !incoming.location().isBlank() ? incoming.location() : current.location());

        String counterparty = isFieldLocked(locked, "counterpartyType") || isFieldLocked(locked, "oppositeParties")
                ? current.counterpartyType()
                : (incoming.counterpartyType() != null && !incoming.counterpartyType().isBlank() ? incoming.counterpartyType() : current.counterpartyType());

        Integer propSize = isFieldLocked(locked, "propertySizeSqMeters")
                ? current.propertySizeSqMeters()
                : (incoming.propertySizeSqMeters() != null ? incoming.propertySizeSqMeters() : current.propertySizeSqMeters());

        return new ExtractedFactsDTO(domain, amount, location, counterparty, propSize);
    }

    private static boolean isBlank(String val) {
        return val == null || val.isBlank();
    }

    private boolean isFieldLocked(Set<String> locked, String fieldName) {
        if (locked == null || locked.isEmpty() || fieldName == null) return false;
        return locked.stream().anyMatch(l -> l.equalsIgnoreCase(fieldName) || l.equalsIgnoreCase(fieldName.replace("_", "")));
    }

    private record ScalarStringResult(String value, boolean mutated) {}
    private record ListResult<T>(List<T> items, boolean mutated) {}
    private record ChronologyResult(List<ChronologyEvent> items, boolean mutated) {}
}
