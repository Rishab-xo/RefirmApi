package com.app.refirm.templates.controller.dto;

/**
 * Payload for direct 0-token manual lawyer edits to an AI block or canonical DocumentBlock.
 */
public record UpdateBlockRequest(
        String manualMarkdownContent,
        Boolean lockBlock,
        String rawContent
) {
    public UpdateBlockRequest(String manualMarkdownContent, Boolean lockBlock) {
        this(manualMarkdownContent, lockBlock, null);
    }
}
