package com.app.refirm.arguments.service;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strips private counsel-only preparation sections (checklist gaps, clarifications, weaknesses,
 * bench grills, strategic advisories) from a {@link WorkspaceArgumentSheet} before injecting its
 * positive courtroom submissions into court-facing Drafting v2 prompts.
 */
@Component
public class ArgumentSheetPublicSanitizer {

    private static final int MAX_PUBLIC_EXCERPT_CHARS = 6000;
    private static final Pattern HEADING_LINE = Pattern.compile("^(#{1,6})\\s+(.+)$");

    private static final List<String> PRIVATE_HEADING_KEYWORDS = List.of(
            "preparation before the hearing",
            "clarifications",
            "bench grill",
            "rebuttal",
            "adversary",
            "pre-hearing evidence checklist",
            "weakness",
            "proof gap",
            "strategic advisory",
            "risk assessment",
            "internal"
    );

    public String extractCourtSafeSubmissions(WorkspaceArgumentSheet sheet) {
        if (sheet == null) {
            return "";
        }
        String cleanedMarkdown = sanitizeMarkdownForPublicFiling(sheet.getRenderedMarkdown());
        if (!cleanedMarkdown.isBlank()) {
            return cleanedMarkdown.length() > MAX_PUBLIC_EXCERPT_CHARS
                    ? cleanedMarkdown.substring(0, MAX_PUBLIC_EXCERPT_CHARS)
                    : cleanedMarkdown;
        }
        if (sheet.getArgumentDossier() != null && sheet.getArgumentDossier().coreSubmissions() != null
                && !sheet.getArgumentDossier().coreSubmissions().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (var sub : sheet.getArgumentDossier().coreSubmissions()) {
                if (sub.title() != null && !sub.title().isBlank()) {
                    sb.append("- **").append(sub.title()).append("**");
                    if (sub.legalProposition() != null && !sub.legalProposition().isBlank()) {
                        sb.append(": ").append(sub.legalProposition());
                    }
                    sb.append("\n");
                }
            }
            String joined = sb.toString().trim();
            return joined.length() > MAX_PUBLIC_EXCERPT_CHARS
                    ? joined.substring(0, MAX_PUBLIC_EXCERPT_CHARS)
                    : joined;
        }
        return "";
    }

    public String sanitizeMarkdownForPublicFiling(String rawMarkdown) {
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return "";
        }
        String[] lines = rawMarkdown.replace("\r\n", "\n").split("\n", -1);
        StringBuilder out = new StringBuilder();
        int skipUntilLevel = Integer.MAX_VALUE;

        for (String line : lines) {
            String trimmed = line.trim();

            // Strip private advisory blockquotes
            if (trimmed.startsWith(">") && trimmed.toLowerCase(Locale.ROOT).contains("strategic advisory")) {
                continue;
            }

            Matcher headingMatcher = HEADING_LINE.matcher(trimmed);
            if (headingMatcher.matches()) {
                int level = headingMatcher.group(1).length();
                String headingTitle = headingMatcher.group(2).trim().toLowerCase(Locale.ROOT);

                if (level <= skipUntilLevel) {
                    skipUntilLevel = Integer.MAX_VALUE;
                }
                if (skipUntilLevel == Integer.MAX_VALUE && isPrivateHeading(headingTitle)) {
                    skipUntilLevel = level;
                    continue;
                }
            }

            if (skipUntilLevel != Integer.MAX_VALUE) {
                continue;
            }
            out.append(line).append("\n");
        }

        return out.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    private boolean isPrivateHeading(String lowerTitle) {
        for (String kw : PRIVATE_HEADING_KEYWORDS) {
            if (lowerTitle.contains(kw)) {
                return true;
            }
        }
        return false;
    }
}
