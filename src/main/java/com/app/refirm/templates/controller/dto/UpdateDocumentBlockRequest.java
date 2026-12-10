package com.app.refirm.templates.controller.dto;

public record UpdateDocumentBlockRequest(
        String rawContent,
        Boolean lockBlock,
        String title
) {}
