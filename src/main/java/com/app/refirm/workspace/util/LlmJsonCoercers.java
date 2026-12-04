package com.app.refirm.workspace.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Reusable Jackson deserializers that gracefully coerce unexpected JSON arrays or objects
 * emitted by LLMs into flat {@link String} or {@code List<String>} values without data loss.
 */
public final class LlmJsonCoercers {

    private LlmJsonCoercers() {}

    /**
     * Flattens unexpected JSON arrays or objects returned by LLMs into a single non-lossy String.
     */
    public static class CoercingStringDeserializer extends JsonDeserializer<String> {
        public CoercingStringDeserializer() {
        }

        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            JsonNode node = p.getCodec().readTree(p);
            return flattenNodeToString(node);
        }
    }

    /**
     * Flattens unexpected JSON objects or nested arrays inside {@code List<String>} fields with zero data loss.
     */
    public static class CoercingStringListDeserializer extends JsonDeserializer<List<String>> {
        public CoercingStringListDeserializer() {
        }

        @Override
        public List<String> deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            JsonNode node = p.getCodec().readTree(p);
            List<String> out = new ArrayList<>();
            collectFlattenedItems(node, out);
            return out;
        }
    }

    private static void collectFlattenedItems(JsonNode node, List<String> out) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (child != null && child.isArray()) {
                    collectFlattenedItems(child, out);
                } else {
                    String s = flattenNodeToString(child);
                    if (s != null && !s.isBlank()) {
                        out.add(s);
                    }
                }
            }
            return;
        }
        String single = flattenNodeToString(node);
        if (single != null && !single.isBlank()) {
            out.add(single);
        }
    }

    private static String flattenNodeToString(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isValueNode()) {
            String text = node.asText();
            if (text == null) {
                return null;
            }
            String trimmed = text.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }
        if (node.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode child : node) {
                String flattened = flattenNodeToString(child);
                if (flattened != null && !flattened.isBlank()) {
                    parts.add(flattened);
                }
            }
            return parts.isEmpty() ? null : String.join(" ", parts);
        }
        if (node.isObject()) {
            List<String> fields = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> entry = it.next();
                String val = flattenNodeToString(entry.getValue());
                if (val != null && !val.isBlank()) {
                    fields.add(entry.getKey() + ": " + val);
                }
            }
            return fields.isEmpty() ? null : String.join(" | ", fields);
        }
        String fallback = node.asText();
        return (fallback == null || fallback.isBlank()) ? null : fallback.trim();
    }
}
