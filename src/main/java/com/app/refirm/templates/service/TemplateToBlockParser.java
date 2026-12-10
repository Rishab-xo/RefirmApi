package com.app.refirm.templates.service;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.TemplateAiBlockSpec;
import com.app.refirm.templates.domain.TemplateCategory;
import com.app.refirm.templates.domain.TemplateManifest;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, pattern-resilient parser converting any OKF template {@code skeletonMarkdown}
 * into canonical {@link DocumentBlock} elements without losing any {@code {{FACT:...}}}
 * or {@code {{AI_BLOCK:...}}} tokens across court pleadings, notices, deeds, and affidavits.
 */
@Component
public class TemplateToBlockParser {

    private static final Pattern AI_BLOCK_LINE_PATTERN = Pattern.compile("\\{\\{AI_BLOCK:([^}]+)\\}\\}");
    private static final Pattern PARTY_KEYWORDS = Pattern.compile(
            "(?i)(?:\\bIN THE MATTER OF:?\\b|\\bVERSUS\\b|\\bBETWEEN:?\\b|\\.\\.\\.\\*{0,3}(?:PETITIONER|RESPONDENT|COMPLAINANT|OPPOSITE PARTY|APPLICANT|ACCUSED|APPELLANT|PLAINTIFF|DEFENDANT))"
    );
    private static final Pattern COURT_HEADER_KEYWORDS = Pattern.compile(
            "(?i)(?:BEFORE THE HON'BLE|IN THE COURT OF|IN THE HIGH COURT|WRIT PETITION|CRIMINAL MISCELLANEOUS|ORIGINAL APPLICATION|CONSUMER COMPLAINT|SPECIAL LEAVE|SUIT NO\\.|CASE NO\\.|APPLICATION NO\\.)"
    );
    private static final Pattern AFFIDAVIT_KEYWORDS = Pattern.compile(
            "(?i)(?:^#{1,4}\\s*(?:SUPPORTING\\s+)?AFFIDAVIT\\b|\\bsolemnly affirm\\b)"
    );
    private static final Pattern VERIFICATION_KEYWORDS = Pattern.compile(
            "(?i)(?:^#{1,4}\\s*VERIFICATION\\b|\\bVerified at\\b|\\bdo hereby verify\\b)"
    );
    private static final Pattern SIGNATURE_KEYWORDS = Pattern.compile(
            "(?i)(?:_{5,}|\\*\\*(?:PETITIONER|APPLICANT|COMPLAINANT|RESPONDENT|COUNSEL|ADVOCATE|PARTIES|WITNESSES|DEPONENT)\\*\\*|Through Counsel)"
    );

    public List<DocumentBlock> parseSkeleton(TemplateManifest manifest) {
        if (manifest == null || manifest.skeletonMarkdown() == null || manifest.skeletonMarkdown().isBlank()) {
            return List.of();
        }

        Map<String, TemplateAiBlockSpec> aiSpecs = new LinkedHashMap<>();
        if (manifest.aiBlocks() != null) {
            for (TemplateAiBlockSpec spec : manifest.aiBlocks()) {
                aiSpecs.put(spec.blockKey(), spec);
            }
        }

        String normalized = manifest.skeletonMarkdown().replace("\r\n", "\n");
        String[] rawChunks = normalized.split("\\n\\s*\\n");
        List<DocumentBlock> blocks = new ArrayList<>();
        int index = 0;

        for (String chunk : rawChunks) {
            String trimmed = chunk.trim();
            if (trimmed.isEmpty()) {
                continue;
            }

            if (AI_BLOCK_LINE_PATTERN.matcher(trimmed).find()) {
                index = splitAroundAiPlaceholders(trimmed, aiSpecs, blocks, index);
            } else {
                blocks.add(classifyStaticBlock(trimmed, index));
                index++;
            }
        }

        return Collections.unmodifiableList(blocks);
    }

    public CourtFormatProfile inferDefaultFormatProfile(TemplateManifest manifest) {
        if (manifest == null) {
            return CourtFormatProfile.DISTRICT_STANDARD;
        }
        String tid = manifest.templateId() != null ? manifest.templateId().toLowerCase(Locale.ROOT) : "";
        if (tid.contains("const_art226") || tid.contains("rejoinder_affidavit_writ")
                || tid.contains("bnss_sec528") || tid.contains("bnss_sec482") || tid.contains("bnss_sec483")) {
            return CourtFormatProfile.HC_A4;
        }
        if (manifest.category() == TemplateCategory.NOTICES) {
            return CourtFormatProfile.LEGAL_NOTICE;
        }
        return CourtFormatProfile.DISTRICT_STANDARD;
    }

    private int splitAroundAiPlaceholders(
            String chunk,
            Map<String, TemplateAiBlockSpec> aiSpecs,
            List<DocumentBlock> blocks,
            int index
    ) {
        Matcher matcher = AI_BLOCK_LINE_PATTERN.matcher(chunk);
        int cursor = 0;
        while (matcher.find()) {
            String before = chunk.substring(cursor, matcher.start()).trim();
            if (!before.isEmpty()) {
                blocks.add(classifyStaticBlock(before, index++));
            }

            String aiKey = matcher.group(1).trim();
            TemplateAiBlockSpec spec = aiSpecs.get(aiKey);
            String title = spec != null ? spec.title() : aiKey;
            blocks.add(new DocumentBlock(
                    formatBlockId(index++),
                    BlockType.AI_SECTION,
                    BlockRole.AI_BODY,
                    aiKey,
                    title,
                    BlockAlign.JUSTIFY,
                    false,
                    BlockStatus.PENDING_AI,
                    "",
                    "",
                    List.of(),
                    List.of(),
                    spec != null ? Map.of("draftingInstruction", spec.draftingInstruction() != null ? spec.draftingInstruction() : "") : Map.of()
            ));
            cursor = matcher.end();
        }

        String tail = chunk.substring(cursor).trim();
        if (!tail.isEmpty()) {
            blocks.add(classifyStaticBlock(tail, index++));
        }
        return index;
    }

    private DocumentBlock classifyStaticBlock(String content, int index) {
        String id = formatBlockId(index);
        String singleLineUpper = content.toUpperCase(Locale.ROOT);

        if (AFFIDAVIT_KEYWORDS.matcher(content).find()) {
            return new DocumentBlock(id, BlockType.AFFIDAVIT, BlockRole.CLOSING, null,
                    "Affidavit", BlockAlign.JUSTIFY, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        if (VERIFICATION_KEYWORDS.matcher(content).find()) {
            return new DocumentBlock(id, BlockType.VERIFICATION, BlockRole.CLOSING, null,
                    "Verification", BlockAlign.LEFT, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        if (PARTY_KEYWORDS.matcher(content).find()) {
            return new DocumentBlock(id, BlockType.PARTY_BLOCK, BlockRole.PARTIES, null,
                    "Parties", BlockAlign.LEFT, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        if (index <= 2 && (content.startsWith("# ") || COURT_HEADER_KEYWORDS.matcher(content).find())) {
            return new DocumentBlock(id, BlockType.CAUSE_TITLE, BlockRole.HEADER, null,
                    "Cause Title", BlockAlign.CENTER, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        if (SIGNATURE_KEYWORDS.matcher(content).find() && index >= 2) {
            return new DocumentBlock(id, BlockType.SIGNATURE, BlockRole.CLOSING, null,
                    "Signature", BlockAlign.RIGHT, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        if (content.startsWith("### ") && (singleLineUpper.contains("UNDER SECTION")
                || singleLineUpper.contains("APPLICATION") || singleLineUpper.contains("PETITION")
                || singleLineUpper.contains("COMPLAINT") || singleLineUpper.contains("PLAINT")
                || singleLineUpper.contains("AGREEMENT") || singleLineUpper.contains("NOTICE"))) {
            return new DocumentBlock(id, BlockType.SUBJECT_TITLE, BlockRole.HEADER, null,
                    "Subject Title", BlockAlign.CENTER, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        if (content.startsWith("#") || (content.lines().count() == 1 && content.startsWith("**") && content.endsWith("**"))) {
            return new DocumentBlock(id, BlockType.HEADING, BlockRole.BOILERPLATE, null,
                    null, BlockAlign.LEFT, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
        }
        return new DocumentBlock(id, BlockType.PARAGRAPH, BlockRole.BOILERPLATE, null,
                null, BlockAlign.JUSTIFY, false, BlockStatus.STATIC, content, content, List.of(), List.of(), Map.of());
    }

    public static String formatBlockId(int index) {
        return String.format("B%02d", index);
    }
}
