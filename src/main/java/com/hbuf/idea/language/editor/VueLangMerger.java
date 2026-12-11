package com.hbuf.idea.language.editor;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadFeature;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class VueLangMerger {
    private static final JsonFactory JSON = JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private record Property(int start, int end, @Nullable ObjectValue object) {
    }

    private record ObjectValue(int start, int close, int appendOffset, Map<String, Property> properties) {
    }

    private VueLangMerger() {
    }

    static CodeMerge merge(String existing, String generated, String targetPath) {
        ObjectValue target = parseObject(existing, targetPath);
        ObjectValue output = parseObject(generated, "generated Vue Lang JSON for " + targetPath);
        List<CodeMerge.Change> changes = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        // The generated keys belong to the nav namespace when the locale already defines it.
        Property nav = target.properties().get("nav");
        if (nav != null && nav.object() != null) {
            mergeObject(existing, nav.object(), generated, output, "nav.", changes, skipped);
        } else {
            mergeObject(existing, target, generated, output, "", changes, skipped);
        }
        return new CodeMerge(changes, skipped);
    }

    private static void mergeObject(String existing, ObjectValue target, String generated, ObjectValue output,
                                    String path, List<CodeMerge.Change> changes, List<String> skipped) {
        List<Property> additions = new ArrayList<>();
        for (var entry : output.properties().entrySet()) {
            Property current = target.properties().get(entry.getKey());
            Property incoming = entry.getValue();
            if (current == null) {
                additions.add(incoming);
            } else if (current.object() != null && incoming.object() != null && !incoming.object().properties().isEmpty()) {
                mergeObject(existing, current.object(), generated, incoming.object(), path + entry.getKey() + '.', changes, skipped);
            } else {
                skipped.add(path + entry.getKey());
            }
        }
        if (!additions.isEmpty()) {
            changes.add(appendProperties(existing, target, generated, additions));
        }
    }

    private static CodeMerge.Change appendProperties(String existing, ObjectValue target, String generated,
                                                     List<Property> additions) {
        int firstNewline = existing.indexOf('\n', target.start());
        boolean multiline = firstNewline >= 0 && firstNewline < target.close();
        String indent = multiline ? memberIndent(existing, target) : "";
        String spacing = multiline ? "\n" + indent : " ";
        List<String> members = new ArrayList<>();
        for (Property property : additions) {
            String member = generated.substring(property.start(), property.end());
            String originalIndent = lineIndent(generated, property.start());
            if (originalIndent != null && !originalIndent.equals(indent)) {
                member = member.replace("\n" + originalIndent, "\n" + indent);
            }
            members.add(member);
        }
        String prefix = target.properties().isEmpty() ? (multiline ? spacing : "") : "," + spacing;
        return new CodeMerge.Change(target.appendOffset(), prefix + String.join("," + spacing, members));
    }

    private static String memberIndent(String source, ObjectValue object) {
        for (Property property : object.properties().values()) {
            String indent = lineIndent(source, property.start());
            if (indent != null) {
                return indent;
            }
        }
        String indent = lineIndent(source, object.close());
        return indent != null ? indent + "  " : "  ";
    }

    private static @Nullable String lineIndent(String source, int offset) {
        int lineStart = source.lastIndexOf('\n', offset - 1) + 1;
        String prefix = source.substring(lineStart, offset);
        return prefix.isBlank() ? prefix : null;
    }

    private static ObjectValue parseObject(String text, String description) {
        try (JsonParser parser = JSON.createParser(text)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw new IllegalArgumentException("Expected a JSON object in " + description);
            }
            ObjectValue object = readObject(parser);
            if (parser.nextToken() != null) {
                throw new IllegalArgumentException("Unexpected content after the JSON object in " + description);
            }
            return object;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot merge invalid JSON in " + description + ". " + e.getOriginalMessage(), e);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot merge invalid JSON in " + description, e);
        }
    }

    private static ObjectValue readObject(JsonParser parser) throws IOException {
        int start = (int) parser.currentTokenLocation().getCharOffset();
        int appendOffset = start + 1;
        Map<String, Property> properties = new LinkedHashMap<>();
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            int propertyStart = (int) parser.currentTokenLocation().getCharOffset();
            String name = parser.currentName();
            ObjectValue object = null;
            switch (parser.nextToken()) {
                case START_OBJECT -> object = readObject(parser);
                case START_ARRAY -> parser.skipChildren();
                case VALUE_STRING -> parser.finishToken();
                default -> {
                }
            }
            appendOffset = (int) parser.currentLocation().getCharOffset();
            properties.put(name, new Property(propertyStart, appendOffset, object));
        }
        int close = (int) parser.currentTokenLocation().getCharOffset();
        return new ObjectValue(start, close, appendOffset, properties);
    }
}
