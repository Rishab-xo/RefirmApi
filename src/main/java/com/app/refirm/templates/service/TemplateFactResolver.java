package com.app.refirm.templates.service;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateParticular;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic, 0-AI-token fact resolver that extracts and maps case facts from
 * the workspace's CaseFactLedger and DraftingContext into template particular slots.
 */
@Component
public class TemplateFactResolver {

    private static final Logger log = LoggerFactory.getLogger(TemplateFactResolver.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd MMMM yyyy", Locale.ENGLISH);
    private static final Pattern POLICE_STATION_TOKEN_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9.])(?:police\\s+station\\b|p\\.\\s*s\\.?(?=$|[^A-Za-z0-9])|ps\\b)"
    );

    public record ResolutionResult(
            Map<String, String> particulars,
            List<String> warnings
    ) {
        public ResolutionResult {
            particulars = particulars != null ? Collections.unmodifiableMap(new LinkedHashMap<>(particulars)) : Map.of();
            warnings = warnings != null ? List.copyOf(warnings) : List.of();
        }
    }

    public static final Set<String> SUPPORTED_LEDGER_KEYS = Set.of(
            "targetForum.forumName",
            "claimant.name",
            "oppositeParties.primary",
            "oppositeParties.second",
            "oppositeParties.allFormatted",
            "paymentInstrumentHolder.name",
            "disputeAmount",
            "location",
            "limitationMonths",
            "propertySizeSqMeters",
            "primaryStatuteCited",
            "perspectiveClient.name",
            "perspectiveOpposite.name",
            "firNumber",
            "policeStation",
            "caseNumber",
            "cnrNumber",
            "courtName",
            "currentDate",
            "MANUAL"
    );

    /**
     * Resolves all possible particulars for a given template manifest from workspace state.
     * Never guesses or fabricates missing values — only populates non-blank resolved values.
     */
    public Map<String, String> resolveParticularsFromWorkspace(TemplateManifest manifest, LegalWorkspace workspace) {
        return new LinkedHashMap<>(resolveParticularsWithWarnings(manifest, workspace).particulars());
    }

    /**
     * Resolves all possible particulars together with deterministic role/orientation warnings.
     */
    public ResolutionResult resolveParticularsWithWarnings(TemplateManifest manifest, LegalWorkspace workspace) {
        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        if (manifest == null || manifest.particulars() == null || workspace == null) {
            return new ResolutionResult(resolved, warnings);
        }

        CaseFactLedger ledger = workspace.getFactLedger();
        ExtractedFacts facts = ledger != null ? ledger.extractedFacts() : null;
        ExtractedFactsDTO ruleFacts = ledger != null ? ledger.ruleEvaluationFacts() : null;
        DraftingContext draftingContext = workspace.getLatestDraftingContext();

        boolean accusedRoleGuardTripped = false;
        if (isAccusedDefenseCriminalTemplate(manifest)) {
            PartyEntity clientParty = resolveClientPartyForPerspective(workspace, facts);
            if (clientParty != null && clientParty.role() == EntityRole.GOVERNMENT_BODY) {
                accusedRoleGuardTripped = true;
                String offendingName = (clientParty.name() != null && !clientParty.name().isBlank())
                        ? clientParty.name().trim()
                        : "a government body";
                String warning = workspace.getPartyPerspective() == PartyPerspective.OPPOSITE_PARTY_RESPONDENT
                        ? "Party roles look reversed: the workspace is set to represent the accused, but the ledger puts a government body ("
                                + offendingName + ") on the accused side. Check the fact ledger's claimant and opposite parties."
                        : "Party roles conflict with template perspective: template '" + manifest.templateId()
                                + "' represents the accused, but the ledger puts a government body ("
                                + offendingName + ") in the client slot. Check workspace perspective and fact ledger parties.";
                warnings.add(warning);
                log.warn("Party guard tripped for workspace '{}' and template '{}': {}",
                        workspace.getWorkspaceId(), manifest.templateId(), warning);
            }
        }

        for (TemplateParticular particular : manifest.particulars()) {
            String sourceKey = particular.ledgerSourceKey();
            if (sourceKey == null || sourceKey.isBlank() || "MANUAL".equalsIgnoreCase(sourceKey)) {
                continue;
            }
            if (accusedRoleGuardTripped
                    && ("perspectiveClient.name".equals(sourceKey) || "perspectiveOpposite.name".equals(sourceKey))) {
                continue;
            }

            String value = resolveSourceValue(sourceKey, workspace, facts, ruleFacts, draftingContext);
            if (value != null && !value.trim().isEmpty()) {
                resolved.put(particular.key(), value.trim());
            }
        }

        normalizePoliceStationParticular(resolved);
        return new ResolutionResult(resolved, warnings);
    }

    /**
     * Removes redundant standalone "Police Station", "P.S.", or "PS" tokens from {@code police_station}
     * particulars so skeleton prefixes never duplicate the label; removes the key if nothing remains.
     */
    public static void normalizePoliceStationParticular(Map<String, String> particulars) {
        if (particulars == null || !particulars.containsKey("police_station")) {
            return;
        }
        String normalized = normalizePoliceStationValue(particulars.get("police_station"));
        if (normalized == null) {
            particulars.remove("police_station");
        } else {
            particulars.put("police_station", normalized);
        }
    }

    public static String normalizePoliceStationValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String stripped = POLICE_STATION_TOKEN_PATTERN.matcher(raw).replaceAll(" ");
        String tidied = stripped
                .replaceAll("\\s*,\\s*", ", ")
                .replaceAll("(?:,\\s*){2,}", ", ")
                .replaceAll("\\s{2,}", " ")
                .replaceAll("^[\\s,]+|[\\s,]+$", "")
                .trim();
        return tidied.isEmpty() ? null : tidied;
    }

    private static boolean isAccusedDefenseCriminalTemplate(TemplateManifest manifest) {
        return manifest != null
                && manifest.primaryDomain() == LegalDomain.CRIMINAL
                && manifest.targetPerspective() == PartyPerspective.OPPOSITE_PARTY_RESPONDENT;
    }

    private static PartyEntity resolveClientPartyForPerspective(LegalWorkspace workspace, ExtractedFacts facts) {
        if (workspace.getPartyPerspective() == PartyPerspective.OPPOSITE_PARTY_RESPONDENT) {
            return (facts != null && facts.oppositeParties() != null && !facts.oppositeParties().isEmpty())
                    ? facts.oppositeParties().get(0)
                    : null;
        }
        return facts != null ? facts.claimant() : null;
    }

    private String resolveSourceValue(
            String sourceKey,
            LegalWorkspace workspace,
            ExtractedFacts facts,
            ExtractedFactsDTO ruleFacts,
            DraftingContext draftingContext
    ) {
        return switch (sourceKey) {
            case "currentDate" -> LocalDate.now().format(DATE_FORMATTER);

            case "perspectiveClient.name" -> {
                if (workspace.getPartyPerspective() == PartyPerspective.OPPOSITE_PARTY_RESPONDENT) {
                    if (facts != null && facts.oppositeParties() != null && !facts.oppositeParties().isEmpty()) {
                        yield facts.oppositeParties().get(0).name();
                    }
                    yield null;
                } else {
                    if (facts != null && facts.claimant() != null && facts.claimant().name() != null) {
                        yield facts.claimant().name();
                    }
                    yield workspace.getClientName();
                }
            }

            case "perspectiveOpposite.name" -> {
                if (workspace.getPartyPerspective() == PartyPerspective.OPPOSITE_PARTY_RESPONDENT) {
                    if (facts != null && facts.claimant() != null && facts.claimant().name() != null) {
                        yield facts.claimant().name();
                    }
                    yield null;
                } else {
                    if (facts != null && facts.oppositeParties() != null && !facts.oppositeParties().isEmpty()) {
                        yield facts.oppositeParties().get(0).name();
                    }
                    yield null;
                }
            }

            case "claimant.name" -> {
                if (facts != null && facts.claimant() != null && facts.claimant().name() != null) {
                    yield facts.claimant().name();
                }
                yield workspace.getClientName();
            }

            case "oppositeParties.primary" -> {
                if (facts != null && facts.oppositeParties() != null && !facts.oppositeParties().isEmpty()) {
                    yield facts.oppositeParties().get(0).name();
                }
                yield null;
            }

            case "oppositeParties.second" -> {
                if (facts != null && facts.oppositeParties() != null && facts.oppositeParties().size() >= 2) {
                    yield facts.oppositeParties().get(1).name();
                }
                yield null;
            }

            case "oppositeParties.allFormatted" -> {
                if (facts != null && facts.oppositeParties() != null && !facts.oppositeParties().isEmpty()) {
                    List<PartyEntity> ops = facts.oppositeParties();
                    if (ops.size() == 1) {
                        yield ops.get(0).name();
                    }
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < ops.size(); i++) {
                        if (i > 0) sb.append(", ");
                        PartyEntity p = ops.get(i);
                        sb.append(i + 1).append(". ").append(p.name());
                        if (p.role() != null && p.role().name() != null && !p.role().name().isBlank()) {
                            sb.append(" (").append(p.role().name()).append(")");
                        }
                    }
                    yield sb.toString();
                }
                yield null;
            }

            case "paymentInstrumentHolder.name" -> {
                if (facts != null && facts.paymentInstrumentHolder() != null) {
                    yield facts.paymentInstrumentHolder().name();
                }
                yield null;
            }

            case "disputeAmount" -> {
                if (ruleFacts != null && ruleFacts.disputeAmount() != null) {
                    yield String.valueOf(ruleFacts.disputeAmount());
                }
                if (facts != null && facts.estimatedFinancialLoss() != null && facts.estimatedFinancialLoss() > 0) {
                    yield String.format(Locale.ROOT, "%.0f", facts.estimatedFinancialLoss());
                }
                yield null;
            }

            case "location" -> {
                if (ruleFacts != null && ruleFacts.location() != null) {
                    yield ruleFacts.location();
                }
                yield null;
            }

            case "propertySizeSqMeters" -> {
                if (ruleFacts != null && ruleFacts.propertySizeSqMeters() != null) {
                    yield String.valueOf(ruleFacts.propertySizeSqMeters());
                }
                yield null;
            }

            case "targetForum.forumName" -> {
                if (draftingContext != null && draftingContext.targetForum() != null) {
                    yield draftingContext.targetForum().forumName();
                }
                yield null;
            }

            case "limitationMonths" -> {
                if (draftingContext != null && draftingContext.limitationMonths() != null) {
                    int m = draftingContext.limitationMonths();
                    if (m % 12 == 0 && m >= 12) {
                        int years = m / 12;
                        yield (years == 1 ? "1 year (" : years + " years (") + m + " months)";
                    }
                    yield m + " months";
                }
                yield null;
            }

            case "primaryStatuteCited" -> {
                if (draftingContext != null && draftingContext.statutePack() != null && !draftingContext.statutePack().isEmpty()) {
                    StatutePin pin = draftingContext.statutePack().get(0);
                    if (pin.actName() != null && pin.sectionNumber() != null) {
                        yield pin.actName() + " (" + pin.sectionNumber() + ")";
                    } else if (pin.actName() != null) {
                        yield pin.actName();
                    } else if (pin.sectionNumber() != null) {
                        yield pin.sectionNumber();
                    }
                }
                yield null;
            }

            case "courtName" -> {
                if (workspace.getCourtName() != null && !workspace.getCourtName().isBlank()) {
                    yield workspace.getCourtName().trim();
                }
                if (facts != null && facts.courtForum() != null && !facts.courtForum().isBlank()) {
                    yield facts.courtForum().trim();
                }
                if (draftingContext != null && draftingContext.targetForum() != null
                        && draftingContext.targetForum().forumName() != null
                        && !draftingContext.targetForum().forumName().isBlank()) {
                    yield draftingContext.targetForum().forumName().trim();
                }
                yield null;
            }

            case "firNumber" -> {
                if (facts != null && facts.firNumber() != null && !facts.firNumber().isBlank()) {
                    yield facts.firNumber().trim();
                }
                yield null;
            }

            case "policeStation" -> {
                if (facts != null && facts.policeStation() != null && !facts.policeStation().isBlank()) {
                    yield facts.policeStation().trim();
                }
                yield null;
            }

            case "caseNumber" -> {
                if (workspace.getCaseNumber() != null && !workspace.getCaseNumber().isBlank()) {
                    yield workspace.getCaseNumber().trim();
                }
                if (facts != null && facts.firOrCaseNumbers() != null && !facts.firOrCaseNumbers().isEmpty()) {
                    yield facts.firOrCaseNumbers().get(0);
                }
                if (facts != null && facts.firNumber() != null && !facts.firNumber().isBlank()) {
                    yield facts.firNumber().trim();
                }
                yield null;
            }

            case "cnrNumber" -> {
                if (workspace.getCnrNumber() != null && !workspace.getCnrNumber().isBlank()) {
                    yield workspace.getCnrNumber().trim();
                }
                if (facts != null && facts.cnrNumber() != null && !facts.cnrNumber().isBlank()) {
                    yield facts.cnrNumber().trim();
                }
                yield null;
            }

            default -> null;
        };
    }
}
