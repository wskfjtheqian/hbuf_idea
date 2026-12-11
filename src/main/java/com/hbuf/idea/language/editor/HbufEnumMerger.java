package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufEnumFieldElement;
import com.intellij.openapi.project.Project;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class HbufEnumMerger {
    private HbufEnumMerger() {
    }

    static CodeMerge merge(Project project, String existing, String generated, String targetPath) {
        var output = HbufMergeText.parse(project, generated, "generated Hbuf for " + targetPath);
        var generatedEnums = PsiTreeUtil.getChildrenOfTypeAsList(output, HbufEnumElement.class);
        if (generatedEnums.size() != 1) {
            throw new IllegalArgumentException("Expected one generated Hbuf enum for " + targetPath);
        }
        var incoming = generatedEnums.get(0);
        var incomingFields = incoming.getFields();
        if (incomingFields.isEmpty()) {
            return new CodeMerge(List.of(), List.of());
        }

        var target = HbufMergeText.parse(project, existing, "target file " + targetPath);
        var enums = PsiTreeUtil.getChildrenOfTypeAsList(target, HbufEnumElement.class);
        var declaration = findTarget(enums, incoming.getName(), targetPath);
        var existingFields = declaration.getFields();
        String enumName = declaration.getName();

        Set<String> names = new HashSet<>();
        existingFields.forEach(field -> names.add(field.getName()));
        List<HbufEnumFieldElement> additions = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (var field : incomingFields) {
            if (names.add(field.getName())) {
                additions.add(field);
            } else {
                skipped.add(enumName + '.' + field.getName());
            }
        }
        if (additions.isEmpty()) {
            return new CodeMerge(List.of(), skipped);
        }

        long lastId = 0;
        for (var field : existingFields) {
            try {
                lastId = Math.max(lastId, field.getNumber());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid enum ID in " + enumName + '.' + field.getName(), e);
            }
        }
        if (lastId > Integer.MAX_VALUE - additions.size()) {
            throw new IllegalArgumentException("No subsequent enum IDs are available for " + enumName + " in " + targetPath);
        }

        List<String> members = new ArrayList<>();
        for (var field : additions) {
            int start = HbufMergeText.declarationStart(generated, field);
            int end = HbufMergeText.declarationEnd(generated, field);
            var id = field.getId().getTextRange();
            members.add(generated.substring(start, id.getStartOffset()) + (++lastId)
                    + generated.substring(id.getEndOffset(), end));
        }
        var change = HbufMergeText.appendMembers(existing, declaration.getEnumBody().getNode(), members,
                !existingFields.isEmpty(), "enum " + enumName + " in " + targetPath);
        return new CodeMerge(List.of(change), skipped);
    }

    private static HbufEnumElement findTarget(List<HbufEnumElement> enums, String name, String path) {
        List<HbufEnumElement> matches = enums.stream().filter(item -> name.equals(item.getName())).toList();
        if (matches.isEmpty() && "Power".equals(name)) {
            matches = enums.stream().filter(item -> "AdminPower".equals(item.getName())).toList();
        }
        if (matches.isEmpty()) {
            String expected = "Power".equals(name) ? "Power or AdminPower" : name;
            throw new IllegalArgumentException("Expected an existing enum " + expected + " in " + path);
        }
        if (matches.size() > 1) {
            throw new IllegalArgumentException("Multiple enums named " + matches.get(0).getName() + " in " + path);
        }
        return matches.get(0);
    }
}
