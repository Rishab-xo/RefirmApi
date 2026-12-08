package com.app.refirm.templates.service;

import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.TemplateAiBlockSpec;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateParticular;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Deterministic renderer for {@link DocumentBlock} lists.
 * Resolves {@code {{FACT:key}}} inline placeholders inside each block's {@code rawContent}
 * without ever discarding manual edits or resetting modified block text back to {@code skeleton.md}.
 */
@Component
public class DocumentBlockRenderer {

    public record RenderedBlocksResult(
            List<DocumentBlock> resolvedBlocks,
            String renderedMarkdown,
            List<String> missingParticularKeys,
            Map<String, String> generatedAiBlocks
    ) {}

    public RenderedBlocksResult resolveAndRenderMarkdown(
            List<DocumentBlock> blocks,
            Map<String, String> filledParticulars,
            TemplateManifest manifest
    ) {
        if (blocks == null || blocks.isEmpty()) {
            return new RenderedBlocksResult(List.of(), "", List.of(), Map.of());
        }

        Map<String, String> labelByKey = new LinkedHashMap<>();
        if (manifest != null && manifest.particulars() != null) {
            for (TemplateParticular p : manifest.particulars()) {
                labelByKey.put(p.key(), p.label());
            }
        }
        Map<String, String> aiTitleByKey = new LinkedHashMap<>();
        if (manifest != null && manifest.aiBlocks() != null) {
            for (TemplateAiBlockSpec spec : manifest.aiBlocks()) {
                aiTitleByKey.put(spec.blockKey(), spec.title());
            }
        }

        List<DocumentBlock> updatedBlocks = new ArrayList<>(blocks.size());
        Set<String> missingKeys = new LinkedHashSet<>();
        Map<String, String> aiMap = new LinkedHashMap<>();
        StringBuilder rendered = new StringBuilder();

        for (DocumentBlock block : blocks) {
            String raw = block.rawContent() != null ? block.rawContent() : "";
            String resolved;

            if (block.type() == BlockType.AI_SECTION && raw.isBlank()) {
                String title = block.title() != null && !block.title().isBlank()
                        ? block.title()
                        : aiTitleByKey.getOrDefault(block.aiBlockKey(), block.aiBlockKey() != null ? block.aiBlockKey() : "Section");
                resolved = "[AI DRAFT BLOCK: " + title + " — Click 'Auto-Draft Narrative Blocks' to populate]";
                DocumentBlock nextBlock = new DocumentBlock(
                        block.blockId(), block.type(), block.role(), block.aiBlockKey(), block.title(),
                        block.align(), block.locked(), BlockStatus.PENDING_AI, raw, resolved,
                        block.citationsUsed(), block.provenanceRefs(), block.meta()
                );
                updatedBlocks.add(nextBlock);
            } else if (block.type() == BlockType.TABLE) {
                String tableSource = resolveTableRawSource(block, raw);
                resolved = resolveParticularsInText(tableSource, filledParticulars, labelByKey, missingKeys);
                DocumentBlock nextBlock = new DocumentBlock(
                        block.blockId(), block.type(), block.role(), block.aiBlockKey(), block.title(),
                        block.align(), block.locked(), block.status(), raw.isBlank() ? tableSource : raw, resolved,
                        block.citationsUsed(), block.provenanceRefs(), block.meta()
                );
                updatedBlocks.add(nextBlock);
            } else {
                resolved = resolveParticularsInText(raw, filledParticulars, labelByKey, missingKeys);
                if (block.type() == BlockType.AI_SECTION && block.aiBlockKey() != null) {
                    aiMap.put(block.aiBlockKey(), raw);
                }
                BlockStatus nextStatus = (block.type() == BlockType.AI_SECTION && !raw.isBlank() && block.status() == BlockStatus.PENDING_AI)
                        ? BlockStatus.READY
                        : block.status();
                DocumentBlock nextBlock = new DocumentBlock(
                        block.blockId(), block.type(), block.role(), block.aiBlockKey(), block.title(),
                        block.align(), block.locked(), nextStatus, raw, resolved,
                        block.citationsUsed(), block.provenanceRefs(), block.meta()
                );
                updatedBlocks.add(nextBlock);
            }

            if (resolved != null && !resolved.isBlank()) {
                if (!rendered.isEmpty()) {
                    rendered.append("\n\n");
                }
                rendered.append(resolved);
            }
        }

        // Preserve any manifest particulars whose placeholder wasn't present (edge-case completeness)
        if (manifest != null && manifest.particulars() != null) {
            for (TemplateParticular p : manifest.particulars()) {
                String val = filledParticulars != null ? filledParticulars.get(p.key()) : null;
                if (val == null || val.trim().isEmpty()) {
                    // Only track missing if block scanning found or declared empty; check raw blocks
                    if (anyBlockContainsToken(blocks, "{{FACT:" + p.key() + "}}")) {
                        missingKeys.add(p.key());
                    }
                }
            }
        }

        return new RenderedBlocksResult(
                Collections.unmodifiableList(updatedBlocks),
                rendered.toString(),
                List.copyOf(missingKeys),
                Collections.unmodifiableMap(aiMap)
        );
    }

    private boolean anyBlockContainsToken(List<DocumentBlock> blocks, String token) {
        for (DocumentBlock b : blocks) {
            if (b.rawContent() != null && b.rawContent().contains(token)) {
                return true;
            }
        }
        return false;
    }

    private String resolveTableRawSource(DocumentBlock block, String raw) {
        if (raw != null && !raw.isBlank()) {
            return raw;
        }
        if (block.meta() == null || block.meta().isEmpty()) {
            return "";
        }
        Object headersObj = block.meta().get("headers");
        Object rowsObj = block.meta().get("rows");
        List<String> headers = coerceStringList(headersObj);
        List<List<String>> rows = coerceTableRows(rowsObj);
        if (headers.isEmpty() && rows.isEmpty()) {
            return "";
        }
        int colCount = headers.size();
        for (List<String> row : rows) {
            colCount = Math.max(colCount, row.size());
        }
        if (colCount == 0) {
            return "";
        }
        StringBuilder md = new StringBuilder();
        if (!headers.isEmpty()) {
            md.append(formatPipeRow(headers, colCount)).append("\n");
            md.append(formatSeparatorRow(colCount));
            for (List<String> row : rows) {
                md.append("\n").append(formatPipeRow(row, colCount));
            }
        } else {
            List<String> first = rows.get(0);
            md.append(formatPipeRow(first, colCount)).append("\n");
            md.append(formatSeparatorRow(colCount));
            for (int r = 1; r < rows.size(); r++) {
                md.append("\n").append(formatPipeRow(rows.get(r), colCount));
            }
        }
        return md.toString();
    }

    private List<String> coerceStringList(Object obj) {
        if (!(obj instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            out.add(item != null ? item.toString() : "");
        }
        return out;
    }

    private List<List<String>> coerceTableRows(Object obj) {
        if (!(obj instanceof List<?> list)) {
            return List.of();
        }
        List<List<String>> out = new ArrayList<>(list.size());
        for (Object item : list) {
            out.add(coerceStringList(item));
        }
        return out;
    }

    private String formatPipeRow(List<String> cells, int colCount) {
        StringBuilder row = new StringBuilder("|");
        for (int c = 0; c < colCount; c++) {
            String cell = c < cells.size() ? cells.get(c).replace("\r", " ").replace("\n", " ").replace("|", "\\|").trim() : "";
            row.append(" ").append(cell).append(" |");
        }
        return row.toString();
    }

    private String formatSeparatorRow(int colCount) {
        StringBuilder sep = new StringBuilder("|");
        for (int c = 0; c < colCount; c++) {
            sep.append(" --- |");
        }
        return sep.toString();
    }

    private String resolveParticularsInText(
            String text,
            Map<String, String> filledParticulars,
            Map<String, String> labelByKey,
            Set<String> missingKeys
    ) {
        if (text == null || !text.contains("{{FACT:")) {
            return text != null ? text : "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        int len = text.length();
        while (i < len) {
            if (text.startsWith("{{FACT:", i)) {
                int close = text.indexOf("}}", i + 7);
                if (close != -1) {
                    String key = text.substring(i + 7, close).trim();
                    String val = filledParticulars != null ? filledParticulars.get(key) : null;
                    if (val != null && !val.trim().isEmpty()) {
                        sb.append(val.trim());
                    } else {
                        String label = labelByKey.containsKey(key) ? labelByKey.get(key) : humanizeKey(key);
                        sb.append("[FILL: ").append(label).append("]");
                        missingKeys.add(key);
                    }
                    i = close + 2;
                    continue;
                }
            }
            sb.append(text.charAt(i));
            i++;
        }
        return sb.toString();
    }

    public static String humanizeKey(String key) {
        if (key == null || key.isBlank()) {
            return "Field";
        }
        String spaced = key.replace('.', ' ')
                .replace('_', ' ')
                .replaceAll("([a-z])([A-Z])", "$1 $2")
                .trim();
        String[] words = spaced.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0)));
            if (w.length() > 1) {
                sb.append(w.substring(1));
            }
        }
        return sb.toString();
    }
}
