package com.app.refirm.triage.pipeline.impl;

import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.rules.model.StatuteRule;
import com.app.refirm.rules.registry.StatuteRegistry;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.ResolvedForum;
import com.app.refirm.triage.pipeline.ForumResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@Primary
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DslForumResolver implements ForumResolver {

    private final StatuteRegistry statuteRegistry;

    public DslForumResolver() {
        this(null);
    }

    @Autowired
    public DslForumResolver(@Nullable StatuteRegistry statuteRegistry) {
        this.statuteRegistry = statuteRegistry;
    }

    @Override
    public boolean supports(com.app.refirm.triage.domain.LegalDomain domain) {
        if (domain == null) return false;
        LegalDomain rulesDomain = LegalDomain.fromStringSafe(domain.name());
        if (rulesDomain == LegalDomain.CONSUMER) return true;
        return rulesDomain != LegalDomain.UNKNOWN && statuteRegistry != null && !statuteRegistry.findByDomain(rulesDomain).isEmpty();
    }

    @Override
    public ResolvedForum resolve(ExtractedFacts facts, String userLocation) {
        if (facts == null || facts.domain() == null) {
            return new ResolvedForum("Appropriate District Commission / Court", "Standard Statutory Filing", "Default Fallback");
        }

        double financialLoss = facts.estimatedFinancialLoss() != null ? facts.estimatedFinancialLoss() : 0.0;
        String locationSuffix = (userLocation != null && !userLocation.isBlank()) ? " (" + userLocation + ")" : "";

        LegalDomain rulesDomain = LegalDomain.fromStringSafe(facts.domain().name());

        // 1. Explicit Deterministic Consumer Routing (CPA 2019 / 2021 Tiers)
        final String consumerCaveat = " (Note: 2021 Rules thresholds apply to value of goods/services paid as consideration, not total damages claimed; unfair contract challenges follow Rs. 10 Crore State/National split under ss.47(1)(a)(ii) & 58(1)(a)(ii).)";
        if (rulesDomain == LegalDomain.CONSUMER) {
            if (financialLoss <= 5_000_000.0) { // <= 50 Lakhs
                return new ResolvedForum(
                        "District Consumer Disputes Redressal Commission (DCDRC)" + locationSuffix,
                        "Section 35 Consumer Complaint via e-Daakhil",
                        "District Commission pecuniary limit (<= Rs. 50 Lakhs)" + consumerCaveat
                );
            } else if (financialLoss <= 20_000_000.0) { // 50 Lakhs to 2 Crores
                return new ResolvedForum(
                        "State Consumer Disputes Redressal Commission (SCDRC)" + locationSuffix,
                        "Section 47 Consumer Complaint",
                        "State Commission pecuniary limit (Rs. 50 Lakhs to Rs. 2 Crores)" + consumerCaveat
                );
            } else {
                return new ResolvedForum(
                        "National Consumer Disputes Redressal Commission (NCDRC), New Delhi",
                        "Section 58 Consumer Complaint",
                        "Claim of Rs. " + financialLoss + " exceeds Rs. 2 Crores" + consumerCaveat
                );
            }
        }

        // 1b. Deterministic Real Estate / RERA Routing
        if (facts.domain() == com.app.refirm.triage.domain.LegalDomain.REAL_ESTATE) {
            return new ResolvedForum(
                    "Real Estate Regulatory Authority (RERA)" + locationSuffix,
                    "Section 31 Complaint via State RERA Portal",
                    "Statutory jurisdiction under Section 31 of RERA 2016"
            );
        }

        Map<String, StatuteRule> domainRules = (statuteRegistry != null) ? statuteRegistry.findByDomain(rulesDomain) : Map.of();

        // 2. Fuzzy Match the LLM's Extracted Statute Name / Anomalies against active/transitional domain rules
        StatuteRule matchedRule = null;
        if (domainRules != null && !domainRules.isEmpty() && facts.factualAnomalies() != null) {
            for (String anomaly : facts.factualAnomalies()) {
                if (anomaly == null) continue;
                String cleanAnomaly = anomaly.toLowerCase().replaceAll("[^a-z0-9]", "");
                if (cleanAnomaly.isEmpty()) continue;
                for (StatuteRule rule : domainRules.values()) {
                    if (rule == null || rule.isRepealed()) continue;
                    String cleanRuleName = rule.statuteName() != null ? rule.statuteName().toLowerCase().replaceAll("[^a-z0-9]", "") : "";
                    if (!cleanRuleName.isEmpty() && (cleanRuleName.contains(cleanAnomaly) || cleanAnomaly.contains(cleanRuleName))) {
                        matchedRule = rule;
                        break;
                    }
                }
                if (matchedRule != null) break;
            }
        }

        // Do NOT blindly pick the alphabetically first statute with a tribunal (prevents Chit Fund/ESI/JJB misrouting).
        if (matchedRule == null) {
            return resolveDomainDefaultForum(rulesDomain, locationSuffix);
        }

        // Special handling for RERA in Civil Property / Tenancy domains
        if (matchedRule.statuteName() != null && matchedRule.statuteName().toLowerCase().contains("real estate")) {
            return new ResolvedForum(
                    "Real Estate Regulatory Authority (RERA)" + locationSuffix,
                    "Section 31 Complaint via State RERA Portal",
                    "Statutory jurisdiction under Section 31 of RERA 2016"
            );
        }

        // 3. Dynamic Pecuniary Routing (Supports both Tiers and Flat Limits)
        var pecuniary = matchedRule.pecuniaryJurisdiction();
        if (pecuniary != null && Boolean.TRUE.equals(pecuniary.hasLimit())) {

            // Scenario A: Tiered Limits
            if (pecuniary.tribunalTiers() != null && !pecuniary.tribunalTiers().isEmpty()) {
                for (var tier : pecuniary.tribunalTiers()) {
                    double min = tier.minimumThreshold() != null ? tier.minimumThreshold() : 0.0;
                    double max = tier.maximumThreshold() != null ? tier.maximumThreshold() : Double.MAX_VALUE;
                    if (financialLoss >= min && financialLoss <= max) {
                        return new ResolvedForum(tier.designatedTribunal() + locationSuffix, "Statutory Complaint", "Dynamic Tier Match from " + matchedRule.statuteName());
                    }
                }
            }
            // Scenario B: Flat Limits
            else {
                double min = pecuniary.minimumThreshold() != null ? pecuniary.minimumThreshold() : 0.0;
                double max = pecuniary.maximumThreshold() != null ? pecuniary.maximumThreshold() : Double.MAX_VALUE;
                if (financialLoss >= min && financialLoss <= max && matchedRule.jurisdictionalRouting() != null
                        && matchedRule.jurisdictionalRouting().designatedTribunal() != null) {
                    return new ResolvedForum(matchedRule.jurisdictionalRouting().designatedTribunal() + locationSuffix, "Statutory Complaint", "Dynamic Flat Limit Match from " + matchedRule.statuteName());
                } else {
                    return new ResolvedForum("Competent Civil Court / Statutory Authority" + locationSuffix, "Standard Filing", "Outside special tribunal pecuniary bounds for " + matchedRule.statuteName());
                }
            }
        }

        // 4. Matched-Statute Forum
        String defaultTribunal = matchedRule.jurisdictionalRouting() != null ? matchedRule.jurisdictionalRouting().designatedTribunal() : null;
        return new ResolvedForum(
                (defaultTribunal != null ? defaultTribunal : "Appropriate Civil Court") + locationSuffix,
                "Standard Filing",
                "Default Routing from " + matchedRule.statuteName()
        );
    }

    private ResolvedForum resolveDomainDefaultForum(LegalDomain rulesDomain, String locationSuffix) {
        if (rulesDomain == null) {
            return new ResolvedForum("Appropriate District Commission / Court" + locationSuffix, "Standard Statutory Filing", "Default Domain Fallback");
        }
        return switch (rulesDomain) {
            case CRIMINAL -> new ResolvedForum("Competent Magistrate / Court of Session" + locationSuffix, "BNSS / Criminal Filing", "General criminal jurisdiction fallback");
            case BANKING -> new ResolvedForum("Debts Recovery Tribunal / Competent Civil Court" + locationSuffix, "Statutory / Civil Recovery Filing", "General banking jurisdiction fallback");
            case CORPORATE -> new ResolvedForum("National Company Law Tribunal (NCLT) / Competent Commercial Court" + locationSuffix, "Statutory Corporate Filing", "General corporate jurisdiction fallback");
            case EMPLOYMENT -> new ResolvedForum("Labour Court / Industrial Tribunal / Competent Civil Court" + locationSuffix, "Labour / Service Claim", "General employment jurisdiction fallback");
            case FAMILY -> new ResolvedForum("Family Court / Competent District Court" + locationSuffix, "Family Court Petition", "General family jurisdiction fallback");
            case TAXATION -> new ResolvedForum("Appropriate Tax Assessing / Appellate Authority" + locationSuffix, "Statutory Tax Appeal", "General taxation jurisdiction fallback");
            case ENVIRONMENTAL -> new ResolvedForum("National Green Tribunal (NGT)" + locationSuffix, "Section 14 / 15 NGT Application", "General environmental jurisdiction fallback");
            case IP -> new ResolvedForum("District Court / High Court (Commercial Division)" + locationSuffix, "IP Commercial Suit", "General intellectual property jurisdiction fallback");
            case CONSTITUTIONAL -> new ResolvedForum("High Court (Article 226) / Supreme Court (Article 32)" + locationSuffix, "Writ Petition", "General constitutional writ jurisdiction fallback");
            case CYBER -> new ResolvedForum("Adjudicating Officer (IT Act s.46) / Competent Civil Court" + locationSuffix, "Adjudication / Civil Suit", "General cyber jurisdiction fallback");
            case TENANCY -> new ResolvedForum("Rent Controller / Competent Civil Court" + locationSuffix, "Eviction / Tenancy Suit", "General tenancy jurisdiction fallback");
            default -> new ResolvedForum("Competent Civil Court / Commercial Court" + locationSuffix, "Civil Plaint / Standard Filing", "General domain jurisdiction fallback");
        };
    }
}
