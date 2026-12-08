package com.app.refirm.core.service;

import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.StatutePin;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Deterministic domain filter for statutory pin lists.
 * Prevents cross-domain contamination (e.g., Contract Act / Consumer Protection Act leaking
 * into Criminal Bail briefs from prior triage state) while preserving universal procedural/evidence
 * statutes and any Act explicitly invoked in the active narrative or query.
 */
@Component
public class DomainStatuteFilter {

    private static final List<String> UNIVERSAL_ACT_TOKENS = List.of(
            "CONSTITUTION",
            "LIMITATION ACT",
            "BHARATIYA SAKSHYA",
            "SAKSHYA ADHINIYAM",
            "BSA",
            "INDIAN EVIDENCE",
            "EVIDENCE ACT",
            "GENERAL CLAUSES"
    );

    private static final Map<LegalDomain, List<String>> DOMAIN_ACT_TOKENS = buildDomainActTokens();

    private static Map<LegalDomain, List<String>> buildDomainActTokens() {
        Map<LegalDomain, List<String>> m = new EnumMap<>(LegalDomain.class);
        m.put(LegalDomain.CRIMINAL, List.of(
                "BNS", "BNSS", "BSA", "IPC", "CRPC", "INDIAN PENAL CODE", "PENAL CODE",
                "CRIMINAL PROCEDURE", "NAGARIK SURAKSHA", "NYAYA SANHITA", "SAKSHYA",
                "NDPS", "POCSO", "ARMS ACT", "PREVENTION OF CORRUPTION", "PMLA",
                "NEGOTIABLE INSTRUMENTS", "NI ACT", "INFORMATION TECHNOLOGY", "IT ACT",
                "SCHEDULED CASTES", "DOMESTIC VIOLENCE"
        ));
        m.put(LegalDomain.BANKING, List.of(
                "NEGOTIABLE INSTRUMENTS", "NI ACT", "SARFAESI", "RECOVERY OF DEBTS", "RDB",
                "RESERVE BANK", "RBI", "BANKING REGULATION", "PAYMENT AND SETTLEMENT",
                "CONTRACT ACT", "SPECIFIC RELIEF", "INSOLVENCY", "IBC", "BNS", "BNSS",
                "CONSUMER PROTECTION", "LIMITATION"
        ));
        m.put(LegalDomain.CONSUMER, List.of(
                "CONSUMER PROTECTION", "E-COMMERCE", "CONTRACT ACT", "SALE OF GOODS",
                "SPECIFIC RELIEF", "LEGAL METROLOGY", "INSURANCE", "IRDAI", "RBI",
                "RERA", "REAL ESTATE", "INFORMATION TECHNOLOGY", "IT ACT", "MOTOR VEHICLES"
        ));
        m.put(LegalDomain.CIVIL_PROPERTY, List.of(
                "CODE OF CIVIL PROCEDURE", "CPC", "TRANSFER OF PROPERTY", "SPECIFIC RELIEF",
                "REGISTRATION ACT", "STAMP ACT", "EASEMENTS", "PARTITION", "SUCCESSION",
                "RERA", "REAL ESTATE", "CONTRACT ACT", "LIMITATION"
        ));
        m.put(LegalDomain.CONSTITUTIONAL, List.of(
                "CONSTITUTION", "RIGHT TO INFORMATION", "RTI", "ADMINISTRATIVE", "BNSS", "CPC", "BNS"
        ));
        m.put(LegalDomain.CORPORATE, List.of(
                "COMPANIES ACT", "INSOLVENCY", "IBC", "ARBITRATION", "CONTRACT ACT",
                "SEBI", "LLP", "PARTNERSHIP", "COMMERCIAL COURTS", "SPECIFIC RELIEF",
                "COMPETITION", "FOREIGN EXCHANGE", "FEMA"
        ));
        m.put(LegalDomain.CYBER, List.of(
                "INFORMATION TECHNOLOGY", "IT ACT", "DIGITAL PERSONAL DATA", "DPDP",
                "BNS", "BNSS", "BSA", "PAYMENT AND SETTLEMENT", "COPYRIGHT"
        ));
        m.put(LegalDomain.EMPLOYMENT, List.of(
                "INDUSTRIAL DISPUTES", "INDUSTRIAL RELATIONS", "PAYMENT OF WAGES", "WAGES",
                "MINIMUM WAGES", "GRATUITY", "PROVIDENT FUND", "EPF", "EMPLOYEES STATE", "ESI",
                "MATERNITY BENEFIT", "SEXUAL HARASSMENT", "POSH", "CONTRACT ACT",
                "SPECIFIC RELIEF", "SHOPS AND ESTABLISHMENTS"
        ));
        m.put(LegalDomain.ENVIRONMENTAL, List.of(
                "NATIONAL GREEN TRIBUNAL", "NGT", "ENVIRONMENT", "WATER", "AIR",
                "WILDLIFE", "FOREST", "BIOLOGICAL DIVERSITY", "POLLUTION"
        ));
        m.put(LegalDomain.FAMILY, List.of(
                "HINDU MARRIAGE", "SPECIAL MARRIAGE", "HINDU SUCCESSION", "HINDU ADOPTIONS",
                "HINDU MINORITY", "GUARDIANS AND WARDS", "DOMESTIC VIOLENCE", "PWDVA",
                "DOWRY", "FAMILY COURTS", "MUSLIM WOMEN", "BNSS", "CRPC", "INDIAN DIVORCE"
        ));
        m.put(LegalDomain.IP, List.of(
                "TRADE MARKS", "TRADEMARKS", "COPYRIGHT", "PATENTS", "DESIGNS",
                "GEOGRAPHICAL INDICATIONS", "COMMERCIAL COURTS", "SPECIFIC RELIEF", "CPC", "IT ACT"
        ));
        m.put(LegalDomain.TAXATION, List.of(
                "GOODS AND SERVICES TAX", "CGST", "IGST", "SGST", "UTGST",
                "INCOME-TAX", "INCOME TAX", "CUSTOMS", "CENTRAL EXCISE", "FINANCE ACT"
        ));
        m.put(LegalDomain.TENANCY, List.of(
                "TRANSFER OF PROPERTY", "RENT CONTROL", "MODEL TENANCY", "CPC",
                "SPECIFIC RELIEF", "CONTRACT ACT", "REGISTRATION ACT", "STAMP ACT"
        ));
        m.put(LegalDomain.REAL_ESTATE, List.of(
                "RERA", "REAL ESTATE", "TRANSFER OF PROPERTY", "CONSUMER PROTECTION",
                "CONTRACT ACT", "SPECIFIC RELIEF", "REGISTRATION ACT", "CPC"
        ));
        return Collections.unmodifiableMap(m);
    }

    public List<StatutePin> filterByDomain(
            List<StatutePin> statutes,
            LegalDomain effectiveDomain,
            String explicitTextContext
    ) {
        if (statutes == null || statutes.isEmpty()) {
            return List.of();
        }
        if (effectiveDomain == null || effectiveDomain == LegalDomain.UNKNOWN) {
            return statutes;
        }
        LegalDomain mappedDomain = normalizeLegacyDomain(effectiveDomain);
        List<String> allowedTokens = DOMAIN_ACT_TOKENS.getOrDefault(mappedDomain, List.of());
        String contextUpper = explicitTextContext != null ? explicitTextContext.toUpperCase(Locale.ROOT) : "";

        List<StatutePin> filtered = new ArrayList<>();
        for (StatutePin pin : statutes) {
            if (pin == null || pin.actName() == null || pin.actName().isBlank()) {
                continue;
            }
            String actUpper = pin.actName().trim().toUpperCase(Locale.ROOT).replace('_', ' ');

            if (matchesAnyToken(actUpper, UNIVERSAL_ACT_TOKENS)) {
                filtered.add(pin);
                continue;
            }
            if (matchesAnyToken(actUpper, allowedTokens)) {
                filtered.add(pin);
                continue;
            }
            if (!contextUpper.isBlank() && isActExplicitlyMentioned(actUpper, contextUpper)) {
                filtered.add(pin);
                continue;
            }
            // If act belongs to a known foreign domain and NOT the effective domain, exclude it.
            // If an act is completely unknown/special, retain it safely.
            if (!belongsToAnyForeignDomain(actUpper, mappedDomain)) {
                filtered.add(pin);
            }
        }
        return filtered;
    }

    private LegalDomain normalizeLegacyDomain(LegalDomain domain) {
        return switch (domain) {
            case CONSUMER_RIGHTS, MEDICAL_NEGLIGENCE -> LegalDomain.CONSUMER;
            case BANKING_FINANCE -> LegalDomain.BANKING;
            default -> domain;
        };
    }

    private boolean matchesAnyToken(String actUpper, List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return false;
        for (String tok : tokens) {
            if (actUpper.contains(tok)) {
                return true;
            }
        }
        return false;
    }

    private boolean belongsToAnyForeignDomain(String actUpper, LegalDomain currentDomain) {
        for (Map.Entry<LegalDomain, List<String>> entry : DOMAIN_ACT_TOKENS.entrySet()) {
            if (entry.getKey() == currentDomain) continue;
            if (matchesAnyToken(actUpper, entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    private boolean isActExplicitlyMentioned(String actUpper, String contextUpper) {
        String normalizedAct = actUpper.replaceAll("\\bOF\\s+\\d{4}\\b", "")
                .replaceAll(",?\\s*\\d{4}$", "")
                .replaceAll("\\s+", " ")
                .trim();
        return normalizedAct.length() >= 4 && contextUpper.contains(normalizedAct);
    }
}
