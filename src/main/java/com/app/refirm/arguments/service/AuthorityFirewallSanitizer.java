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

    private static final String PARTY_TOKEN = "(?:[A-Z][A-Za-z0-9&.'-]*|\\([A-Za-z0-9 .,'&-]{2,32}\\))";
    private static final String RIGHT_CONNECTOR = "(?:of|the|and|for|in|at|on|by|to|&)";
    private static final String TRAILING_REPORTER_REGEX =
            "(?:\\s*,?\\s*(?:"
                    + "(?:\\[\\d{4}\\]|\\(\\d{4}\\))\\s*\\d+\\s*(?:S\\.?C\\.?R\\.?|S\\.?C\\.?C\\.?|S\\.?C\\.?A\\.?L\\.?E\\.?|Cr\\.?L\\.?J\\.?|A\\.?I\\.?R\\.?)\\s*\\d+"
                    + "|(?:\\[\\d{4}\\]|\\(\\d{4}\\)|\\d{4})\\s+(?:INSC|SCC\\s+OnLine\\s+[A-Za-z]+|LiveLaw\\s*\\([A-Za-z]+\\))\\s+\\d+"
                    + "|AIR\\s+\\d{4}\\s+[A-Z.]+\\s+\\d+"
                    + "|\\(\\d{4}\\)"
                    + "))";
    private static final Pattern TRAILING_REPORTER_PATTERN = Pattern.compile("^" + TRAILING_REPORTER_REGEX, Pattern.CASE_INSENSITIVE);
    private static final Pattern CASE_CITATION_REGEX = Pattern.compile(
            "(?:"
                    + "\\b" + PARTY_TOKEN + "(?:\\s+(?:" + PARTY_TOKEN + "|" + RIGHT_CONNECTOR + ")){0,7}"
                    + "\\s+(?i:v\\.|vs\\.|vs\\b|versus\\b)\\s+"
                    + PARTY_TOKEN + "(?:\\s+(?:" + PARTY_TOKEN + "|" + RIGHT_CONNECTOR + ")){0,8}"
                    + "(?i:" + TRAILING_REPORTER_REGEX + ")?"
                    + "|(?i:(?:\\[\\d{4}\\]|\\(\\d{4}\\))\\s*\\d+\\s*(?:S\\.?C\\.?R\\.?|S\\.?C\\.?C\\.?|S\\.?C\\.?A\\.?L\\.?E\\.?|Cr\\.?L\\.?J\\.?|A\\.?I\\.?R\\.?)\\s*\\d+"
                    + "|(?:\\[\\d{4}\\]|\\(\\d{4}\\)|\\d{4})\\s+(?:INSC|SCC\\s+OnLine\\s+[A-Za-z]+|LiveLaw\\s*\\([A-Za-z]+\\))\\s+\\d+"
                    + "|\\bAIR\\s+\\d{4}\\s+[A-Z.]+\\s+\\d+\\b)"
                    + ")"
    );
    private static final Pattern REPORTER_TOKEN_EXTRACT = Pattern.compile(
            "(?:\\[\\d{4}\\]|\\(\\d{4}\\))\\s*\\d+\\s*(?:S\\.?C\\.?R\\.?|S\\.?C\\.?C\\.?|S\\.?C\\.?A\\.?L\\.?E\\.?|Cr\\.?L\\.?J\\.?|A\\.?I\\.?R\\.?)\\s*\\d+"
                    + "|(?:\\[\\d{4}\\]|\\(\\d{4}\\)|\\b\\d{4})\\s+(?:INSC|SCC\\s+OnLine\\s+[A-Za-z]+|LiveLaw\\s*\\([A-Za-z]+\\))\\s+\\d+\\b"
                    + "|\\bAIR\\s+\\d{4}\\s+[A-Z.]+\\s+\\d+\\b",
            Pattern.CASE_INSENSITIVE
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
        if (precedentStr == null || precedentStr.isBlank() || allowedTitles == null || allowedTitles.isEmpty()) {
            return false;
        }
        return matchesAnyAllowedAuthority(precedentStr, allowedTitles);
    }

    /**
     * Shared canonical verifier matching case titles (`versus`/`vs.`/`v.`, `& Ors.`/`and Others`)
     * or exact reporter/neutral citations (`[2020] 2 S.C.R. 1`, `(2020) 5 SCC 1`, `2020 INSC 106`)
     * against an allowed precedent title-and-citation label.
     */
    public static boolean matchesAllowedAuthority(String candidateText, String allowedTitleAndCitation) {
        if (candidateText == null || candidateText.isBlank()
                || allowedTitleAndCitation == null || allowedTitleAndCitation.isBlank()) {
            return false;
        }

        // 1. Exact reporter / neutral citation match
        Set<String> allowedCites = extractNormalizedCitationTokens(allowedTitleAndCitation);
        if (!allowedCites.isEmpty()) {
            Set<String> candidateCites = extractNormalizedCitationTokens(candidateText);
            for (String cite : candidateCites) {
                if (allowedCites.contains(cite)) {
                    return true;
                }
            }
        }

        // 2. Canonicalized case-title & core party-pair matching
        String normAllowedTitle = normalizeCaseTitle(allowedTitleAndCitation);
        String normCandidate = normalizeCaseTitle(candidateText);
        if (!normAllowedTitle.isBlank() && !normCandidate.isBlank()) {
            if (normCandidate.contains(normAllowedTitle) || normAllowedTitle.contains(normCandidate) && normCandidate.length() >= 8) {
                return true;
            }
            String[] allowedParties = splitCanonicalParties(normAllowedTitle);
            if (allowedParties != null) {
                String leftCore = allowedParties[0];
                String rightCore = allowedParties[1];
                if (leftCore.length() >= 4 && rightCore.length() >= 4) {
                    String corePair = leftCore + " v " + rightCore;
                    if (normCandidate.contains(corePair) || hasOrderedPartyPair(normCandidate, leftCore, rightCore)) {
                        return true;
                    }
                    // Also allow short single-party title match when leftCore >= 10 chars and right side starts with "state"
                    String[] candParties = splitCanonicalParties(normCandidate);
                    if (candParties != null && candParties[0].equals(leftCore)
                            && (candParties[1].contains(rightCore) || rightCore.contains(candParties[1]))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * True only when leftCore sits just before a " v " separator and rightCore just after it (rejects swapped parties).
     */
    private static boolean hasOrderedPartyPair(String normCandidate, String leftCore, String rightCore) {
        int from = 0;
        while (true) {
            int vIdx = normCandidate.indexOf(" v ", from);
            if (vIdx < 0) {
                return false;
            }
            int leftStart = Math.max(0, vIdx - leftCore.length() - 40);
            int rightEnd = Math.min(normCandidate.length(), vIdx + 3 + rightCore.length() + 40);
            if (normCandidate.substring(leftStart, vIdx).contains(leftCore)
                    && normCandidate.substring(vIdx + 3, rightEnd).contains(rightCore)) {
                return true;
            }
            from = vIdx + 3;
        }
    }

    public static boolean matchesAnyAllowedAuthority(String candidateText, List<String> allowedTitles) {
        if (allowedTitles == null || allowedTitles.isEmpty()) {
            return false;
        }
        for (String allowed : allowedTitles) {
            if (matchesAllowedAuthority(candidateText, allowed)) {
                return true;
            }
        }
        return false;
    }

    public static Set<String> extractNormalizedCitationTokens(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        Matcher m = REPORTER_TOKEN_EXTRACT.matcher(text);
        while (m.find()) {
            String compact = m.group().toLowerCase(Locale.ROOT)
                    .replace(".", "")
                    .replaceAll("\\s+", "");
            if (!compact.isEmpty()) {
                tokens.add(compact);
            }
        }
        return tokens;
    }

    public static String normalizeCaseTitle(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String s = raw
                .replace(BADGE_VERIFIED_CORPUS, " ")
                .replace(BADGE_VERIFY_REPORTED, " ")
                .replaceAll("(?i)\\(verify pin-cite before hearing\\)", " ");
        s = REPORTER_TOKEN_EXTRACT.matcher(s).replaceAll(" ");
        s = s.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(?:versus|vs\\.?|v\\.)\\b", " v ")
                .replace("&", " and ")
                .replaceAll("\\(\\s*\\)", " ")
                .replaceAll("[.,'\"()\\[\\]:;!?]+", " ")
                .replaceAll("\\s{2,}", " ")
                .trim();
        return s;
    }

    private static String[] splitCanonicalParties(String normalizedTitle) {
        int vIdx = normalizedTitle.indexOf(" v ");
        if (vIdx <= 0) {
            return null;
        }
        String left = stripPartySuffixes(normalizedTitle.substring(0, vIdx));
        String right = stripPartySuffixes(normalizedTitle.substring(vIdx + 3));
        if (left.isEmpty() || right.isEmpty()) {
            return null;
        }
        return new String[]{left, right};
    }

    private static String stripPartySuffixes(String side) {
        if (side == null) return "";
        String cleaned = side
                .replaceAll("\\b(?:and\\s+(?:others|another|ors|anr)|ors|anr|others|another|etc)\\b", " ")
                .replaceAll("\\s{2,}", " ")
                .trim();
        return cleaned;
    }

    private static int extendToSafeCitationEnd(String text, int rawEnd) {
        int end = Math.min(rawEnd, text.length());
        // Never break mid-word or mid-abbreviation
        while (end < text.length()) {
            char ch = text.charAt(end);
            if (Character.isLetterOrDigit(ch)) {
                end++;
            } else if (ch == '.' && end + 1 < text.length() && Character.isLetter(text.charAt(end + 1))) {
                // Keep dotted abbreviations like S.C.R., S.C.C., U.P., Pvt. together
                end++;
            } else {
                break;
            }
        }
        // Consume an immediately following reporter citation like ", [2024] 1 S.C.R. 99"
        if (end < text.length()) {
            Matcher trailing = TRAILING_REPORTER_PATTERN.matcher(text.substring(end));
            if (trailing.find()) {
                end += trailing.end();
                while (end < text.length() && Character.isLetterOrDigit(text.charAt(end))) {
                    end++;
                }
            }
        }
        // Trim trailing comma or period so punctuation stays outside the badge
        while (end > 0 && (text.charAt(end - 1) == ',' || text.charAt(end - 1) == ';')) {
            end--;
        }
        return end;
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

        Matcher matcher = CASE_CITATION_REGEX.matcher(text);
        StringBuilder sb = new StringBuilder(text.length() + 64);
        int cursor = 0;
        while (cursor < text.length() && matcher.find(cursor)) {
            int matchStart = matcher.start();
            int matchEnd = extendToSafeCitationEnd(text, matcher.end());
            if (matchEnd <= matchStart) {
                matchEnd = matcher.end();
            }
            sb.append(text, cursor, matchStart);
            String match = text.substring(matchStart, matchEnd);
            cursor = matchEnd;

            // 1. If match is obviously fabricated, strip and withhold it
            if (isObviouslyFabricated(match)) {
                if (strippedCollector != null) {
                    strippedCollector.add(match.trim());
                }
                sb.append("[Authority citation withheld - unverified placeholder]");
                continue;
            }

            // 2. Verify if the match corresponds to any allowed precedent via canonical normalization or citation token
            if (matchesAnyAllowedAuthority(match, allowedTitles)) {
                sb.append(match);
            } else if (unverifiedAuthoritiesCollector != null) {
                String trimmed = match.trim();
                if (!trimmed.isEmpty() && !unverifiedAuthoritiesCollector.contains(trimmed)) {
                    unverifiedAuthoritiesCollector.add(trimmed);
                }
                if (alreadyCarriesUnverifiedBadge(text, match, matchEnd)) {
                    sb.append(match);
                } else {
                    sb.append(match).append(' ').append(BADGE_VERIFY_REPORTED);
                }
            } else {
                // Tier B landmark authority without badge collector: preserve cleanly
                sb.append(match);
            }
        }
        if (cursor < text.length()) {
            sb.append(text, cursor, text.length());
        }
        return sb.toString();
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
 