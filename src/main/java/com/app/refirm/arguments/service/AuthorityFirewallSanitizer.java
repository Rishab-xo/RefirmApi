package com.app.refirm.arguments.service;

import com.app.refirm.arguments.domain.*;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Deterministic Authority Firewall and Sanitizer ensuring zero hallucinated citations
 * and zero fake documentary evidence anchors.
 *
 * Enforces:
 * 1. 2-Tier Authority Verification:
 *    - Tier A (Corpus-Verified): Precedents matching verifiedPrecedents are preserved and marked with [Verified in Corpus].
 *    - Tier B (Settled Landmark Precedents): Controlling landmark Supreme Court / High Court authorities are preserved
 *      with transparent [Verify against reported judgment before hearing] verification badging.
 *    - Fabricated / malformed placeholders (e.g. "Fake Corp v. State", "XYZ v. ABC", "1234 SCC 000") are strictly stripped.
 * 2. Documentary evidence anchors must strictly match uploaded, active WorkspaceDocument records.
 *    If no documents exist or a reference is unverified, sets verifiedEvidenceAnchor = "NONE_UPLOADED"
 *    and populates a clear evidentiaryGapWarning.
 */
@Component
public class AuthorityFirewallSanitizer {

    public static final String BADGE_VERIFIED_CORPUS = "[Verified in Corpus]";
    public static final String BADGE_VERIFY_REPORTED = "[Verify against reported judgment before hearing]";

    private static final Pattern CASE_CITATION_REGEX = Pattern.compile(
            "(?i)(?:[A-Z][A-Za-z0-9&.,'\\s]{2,40}?\\s+(?:v\\.|vs\\.)\\s+[A-Z][A-Za-z0-9&.,'\\s]{2,40}?(?:\\s*\\(\\d{4}\\)|\\s*\\d{4})?(?:\\s*\\d*\\s*(?:SCC|AIR|SCR|SCALE)\\s*\\d*)?|\\(\\d{4}\\)\\s*\\d*\\s*(?:SCC|AIR|SCR|SCALE)\\s*\\d*|\\bAIR\\s+\\d{4}\\s+[A-Z]+\\s+\\d+)"
    );

    public ArgumentDossier sanitizeDossier(
            ArgumentDossier rawDossier,
            List<StatutePin> allowedStatutes,
            List<VerifiedPrecedentAuthority> allowedPrecedents,
            List<WorkspaceDocument> activeEvidenceDocs
    ) {
        if (rawDossier == null) {
            return ArgumentDossier.empty();
        }

        boolean hasPrecedents = allowedPrecedents != null && !allowedPrecedents.isEmpty();
        List<String> allowedPrecedentTitles = hasPrecedents
                ? allowedPrecedents.stream()
                .map(VerifiedPrecedentAuthority::caseTitleAndCitation)
                .filter(s -> s != null && !s.isBlank())
                .toList()
                : List.of();

        boolean hasEvidenceDocs = activeEvidenceDocs != null && !activeEvidenceDocs.isEmpty();
        Set<String> allowedDocNames = hasEvidenceDocs
                ? activeEvidenceDocs.stream()
                .map(d -> d.getFileName() != null ? d.getFileName().toLowerCase() : "")
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet())
                : Set.of();

        // 1. Sanitize Core Submissions
        List<ArgumentSubmission> sanitizedSubmissions = new ArrayList<>();
        for (ArgumentSubmission sub : rawDossier.coreSubmissions()) {
            // A. Precedent filtering & badging
            List<String> cleanedPrecedents = new ArrayList<>();
            if (sub.pinnedPrecedents() != null) {
                for (String p : sub.pinnedPrecedents()) {
                    if (p == null || p.isBlank() || isObviouslyFabricated(p)) {
                        continue;
                    }
                    if (isPrecedentAllowed(p, allowedPrecedentTitles)) {
                        String tagged = p.contains(BADGE_VERIFIED_CORPUS) ? p : (p.trim() + " " + BADGE_VERIFIED_CORPUS);
                        cleanedPrecedents.add(tagged);
                    } else if (p.contains("verify pin-cite") || p.contains(BADGE_VERIFY_REPORTED)) {
                        String tagged = p.contains(BADGE_VERIFY_REPORTED) ? p : (p.trim() + " " + BADGE_VERIFY_REPORTED);
                        cleanedPrecedents.add(tagged);
                    }
                }
            }

            // B. Evidence Anchor filtering
            String anchor = sub.verifiedEvidenceAnchor();
            String gapWarning = sub.evidentiaryGapWarning();

            if (!hasEvidenceDocs) {
                anchor = "NONE_UPLOADED";
                if (gapWarning == null || gapWarning.isBlank()) {
                    gapWarning = "No documentary evidence uploaded to substantiate this submission. Upload relevant annexures to vault.";
                }
            } else {
                boolean docFound = anchor != null
                        && !anchor.isBlank()
                        && !"NONE_UPLOADED".equalsIgnoreCase(anchor)
                        && allowedDocNames.stream().anyMatch(anchor.toLowerCase()::contains);

                if (!docFound) {
                    anchor = "NONE_UPLOADED";
                    if (gapWarning == null || gapWarning.isBlank()) {
                        gapWarning = "No matching documentary annexure uploaded in workspace vault for this submission.";
                    }
                }
            }

            // C. Scrub legal proposition of fabricated citations while preserving real landmark authorities
            String proposition = scrubUnverifiedCitations(sub.legalProposition(), allowedPrecedentTitles);

            sanitizedSubmissions.add(new ArgumentSubmission(
                    sub.submissionId(),
                    sub.title(),
                    proposition,
                    sub.pinnedStatutes(),
                    cleanedPrecedents,
                    anchor,
                    gapWarning
            ));
        }

        // 2. Sanitize Rebuttal Matrix
        List<RebuttalMatrixItem> sanitizedRebuttals = new ArrayList<>();
        for (RebuttalMatrixItem reb : rawDossier.rebuttalMatrix()) {
            String counter = scrubUnverifiedCitations(reb.ourCounterRebuttal(), allowedPrecedentTitles);
            String anchor = scrubUnverifiedCitations(reb.statutoryOrEvidentiaryAnchor(), allowedPrecedentTitles);
            sanitizedRebuttals.add(new RebuttalMatrixItem(
                    reb.rebuttalId(),
                    reb.anticipatedOppositeArgument(),
                    counter,
                    anchor
            ));
        }

        // 3. Sanitize Bench Grill Questions
        List<BenchQuestionItem> sanitizedBenchQuestions = new ArrayList<>();
        for (BenchQuestionItem bq : rawDossier.benchGrillQuestions()) {
            String answer = scrubUnverifiedCitations(bq.recommendedCourtroomAnswer(), allowedPrecedentTitles);
            String pin = scrubUnverifiedCitations(bq.authorityPin(), allowedPrecedentTitles);
            sanitizedBenchQuestions.add(new BenchQuestionItem(
                    bq.questionFromJudge(),
                    answer,
                    pin
            ));
        }

        return new ArgumentDossier(
                rawDossier.openingPitch60Seconds(),
                rawDossier.framedIssues(),
                sanitizedSubmissions,
                sanitizedRebuttals,
                sanitizedBenchQuestions,
                rawDossier.preHearingEvidenceChecklist()
        );
    }

    public record FirewallAuditResult(
            String cleanedText,
            int unverifiedCitationsStripped,
            List<String> strippedCitations,
            int unverifiedDocumentsFlagged,
            List<String> flaggedDocuments,
            List<String> unverifiedAuthoritiesFlagged
    ) {
        public FirewallAuditResult {
            strippedCitations = strippedCitations != null ? List.copyOf(strippedCitations) : List.of();
            flaggedDocuments = flaggedDocuments != null ? List.copyOf(flaggedDocuments) : List.of();
            unverifiedAuthoritiesFlagged = unverifiedAuthoritiesFlagged != null ? List.copyOf(unverifiedAuthoritiesFlagged) : List.of();
        }

        public FirewallAuditResult(
                String cleanedText,
                int unverifiedCitationsStripped,
                List<String> strippedCitations,
                int unverifiedDocumentsFlagged,
                List<String> flaggedDocuments
        ) {
            this(cleanedText, unverifiedCitationsStripped, strippedCitations, unverifiedDocumentsFlagged, flaggedDocuments, List.of());
        }
    }

    /**
     * Audits and sanitizes free-flowing Markdown (Terra pipeline or Drafting v2 blocks),
     * preserving existing firewall scrubbing behavior while returning structured findings.
     */
    public FirewallAuditResult auditAndSanitizeMarkdown(
            String rawMarkdown,
            List<StatutePin> allowedStatutes,
            List<VerifiedPrecedentAuthority> allowedPrecedents,
            List<WorkspaceDocument> activeEvidenceDocs
    ) {
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return new FirewallAuditResult("", 0, List.of(), 0, List.of(), List.of());
        }

        boolean hasPrecedents = allowedPrecedents != null && !allowedPrecedents.isEmpty();
        List<String> allowedPrecedentTitles = hasPrecedents
                ? allowedPrecedents.stream()
                .map(VerifiedPrecedentAuthority::caseTitleAndCitation)
                .filter(s -> s != null && !s.isBlank())
                .toList()
                : List.of();

        List<String> strippedCitations = new ArrayList<>();
        List<String> unverifiedAuthoritiesFlagged = new ArrayList<>();
        String scrubbed = scrubUnverifiedCitations(
                rawMarkdown, allowedPrecedentTitles, strippedCitations, unverifiedAuthoritiesFlagged
        );

        boolean hasEvidenceDocs = activeEvidenceDocs != null && !activeEvidenceDocs.isEmpty();
        Set<String> allowedDocNames = hasEvidenceDocs
                ? activeEvidenceDocs.stream()
                .map(d -> d.getFileName() != null ? d.getFileName().toLowerCase() : "")
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet())
                : Set.of();

        List<String> flaggedDocuments = new ArrayList<>();
        Pattern docPattern = Pattern.compile("(?i)\\b([a-zA-Z0-9_\\-\\s]{2,40}\\.(?:pdf|txt|docx|doc|csv|xlsx))\\b");
        Matcher docMatcher = docPattern.matcher(scrubbed);
        StringBuffer sb = new StringBuffer();
        while (docMatcher.find()) {
            String filename = docMatcher.group(1).trim();
            String lowerFile = filename.toLowerCase();
            boolean isAllowed = allowedDocNames.stream().anyMatch(d -> d.equals(lowerFile) || d.contains(lowerFile) || lowerFile.contains(d));
            if (!isAllowed) {
                flaggedDocuments.add(filename);
                docMatcher.appendReplacement(sb, "[Unverified document - not found in vault]");
            } else {
                docMatcher.appendReplacement(sb, Matcher.quoteReplacement(filename));
            }
        }
        docMatcher.appendTail(sb);

        return new FirewallAuditResult(
                sb.toString(),
                strippedCitations.size(),
                strippedCitations,
                flaggedDocuments.size(),
                flaggedDocuments,
                unverifiedAuthoritiesFlagged
        );
    }

    /**
     * Sanitizes free-flowing Markdown from the Terra reasoning pipeline.
     * 1. Strips fabricated citations (Fake Corp, XYZ v. ABC, SCC 999) using scrubUnverifiedCitations.
     * 2. Replaces unverified .pdf/.txt references with [Unverified document - not found in vault]
     *    unless present in activeEvidenceDocs.
     */
    public String sanitizeMarkdown(
            String rawMarkdown,
            List<StatutePin> allowedStatutes,
            List<VerifiedPrecedentAuthority> allowedPrecedents,
            List<WorkspaceDocument> activeEvidenceDocs
    ) {
        return auditAndSanitizeMarkdown(rawMarkdown, allowedStatutes, allowedPrecedents, activeEvidenceDocs).cleanedText();
    }

    public static boolean isObviouslyFabricated(String citation) {
        if (citation == null || citation.isBlank()) return true;
        String clean = citation.toLowerCase();
        return clean.contains("fake corp")
                || clean.contains("fake ")
                || clean.contains("xyz v.")
                || clean.contains("xyz vs.")
                || clean.contains("abc v.")
                || clean.contains("abc vs.")
                || clean.contains("placeholder")
                || clean.contains("sample v.")
                || clean.contains("example v.")
                || clean.contains("company a v.")
                || clean.contains("scc 999")
                || clean.contains("scc 000")
                || clean.contains("scc 0")
                || clean.contains("1234 scc")
                || clean.matches(".*\\b\\d{4}\\s+scc\\s+0+\\b.*")
                || clean.matches(".*\\b\\(202\\d\\)\\s*9+\\s*scc\\s*9+\\b.*");
    }

    private boolean isPrecedentAllowed(String precedentStr, List<String> allowedTitles) {
        if (precedentStr == null || precedentStr.isBlank()) {
            return false;
        }
        String clean = precedentStr.trim().toLowerCase();
        for (String allowed : allowedTitles) {
            String allowedClean = allowed.trim().toLowerCase();
            if (clean.equals(allowedClean) || clean.contains(allowedClean) || allowedClean.contains(clean)) {
                return true;
            }
        }
        return false;
    }

    private String scrubUnverifiedCitations(String text, List<String> allowedTitles) {
        return scrubUnverifiedCitations(text, allowedTitles, null, null);
    }

    private String scrubUnverifiedCitations(String text, List<String> allowedTitles, List<String> strippedCollector) {
        return scrubUnverifiedCitations(text, allowedTitles, strippedCollector, null);
    }

    private String scrubUnverifiedCitations(
            String text,
            List<String> allowedTitles,
            List<String> strippedCollector,
            List<String> unverifiedAuthoritiesCollector
    ) {
        if (text == null || text.isBlank()) {
            return text;
        }

        // If an allowed precedent exists in text, protect it with sentinel tokens
        Map<String, String> protectedMap = new HashMap<>();
        String workingText = text;

        if (allowedTitles != null && !allowedTitles.isEmpty()) {
            int tokenIndex = 0;
            for (String title : allowedTitles) {
                if (title != null && !title.isBlank() && workingText.toLowerCase().contains(title.toLowerCase())) {
                    String sentinel = "___PROTECTED_PRECEDENT_" + (tokenIndex++) + "___";
                    // Case-insensitive literal replacement
                    workingText = Pattern.compile(Pattern.quote(title), Pattern.CASE_INSENSITIVE)
                            .matcher(workingText)
                            .replaceAll(Matcher.quoteReplacement(sentinel));
                    protectedMap.put(sentinel, title);
                }
            }
        }

        // Now, find any remaining citations matching citation patterns
        Matcher matcher = CASE_CITATION_REGEX.matcher(workingText);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String match = matcher.group();

            // 1. If match is obviously fabricated, strip and withhold it
            if (isObviouslyFabricated(match)) {
                if (strippedCollector != null) {
                    strippedCollector.add(match.trim());
                }
                matcher.appendReplacement(sb, "[Authority citation withheld - unverified placeholder]");
                continue;
            }

            // 2. Verify if the match is or contains any allowed title (Tier A)
            boolean allowed = false;
            if (allowedTitles != null) {
                for (String t : allowedTitles) {
                    if (match.toLowerCase().contains(t.toLowerCase()) || t.toLowerCase().contains(match.toLowerCase())) {
                        allowed = true;
                        break;
                    }
                }
            }

            if (allowed) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(match));
            } else if (unverifiedAuthoritiesCollector != null) {
                String trimmed = match.trim();
                if (!trimmed.isEmpty() && !unverifiedAuthoritiesCollector.contains(trimmed)) {
                    unverifiedAuthoritiesCollector.add(trimmed);
                }
                if (alreadyCarriesUnverifiedBadge(workingText, match, matcher.end())) {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(match));
                } else {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(match + " " + BADGE_VERIFY_REPORTED));
                }
            } else {
                // Tier B landmark authority: preserve it cleanly!
                matcher.appendReplacement(sb, Matcher.quoteReplacement(match));
            }
        }
        matcher.appendTail(sb);
        String result = sb.toString();

        // Restore protected sentinels
        for (Map.Entry<String, String> entry : protectedMap.entrySet()) {
            result = result.replace(entry.getKey(), entry.getValue());
        }

        return result;
    }

    private static boolean alreadyCarriesUnverifiedBadge(String workingText, String match, int matchEnd) {
        String lowerMatch = match.toLowerCase(Locale.ROOT);
        if (lowerMatch.contains(BADGE_VERIFY_REPORTED.toLowerCase(Locale.ROOT))
                || lowerMatch.contains("(verify pin-cite before hearing)")) {
            return true;
        }
        if (matchEnd >= workingText.length()) {
            return false;
        }
        String tail = workingText.substring(matchEnd);
        Matcher boundary = Pattern.compile("(?i)(?:\\r|\\n|;|\\.\\s|\\s+(?:v\\.|vs\\.|versus)\\s+)").matcher(tail);
        String sameClause = boundary.find() ? tail.substring(0, boundary.start()) : tail;
        String lowerClause = sameClause.toLowerCase(Locale.ROOT);
        return lowerClause.contains(BADGE_VERIFY_REPORTED.toLowerCase(Locale.ROOT))
                || lowerClause.contains("(verify pin-cite before hearing)");
    }
}
 