package com.hbuf.idea.language.generator;

import com.hbuf.idea.language.psi.HbufAnnotationElement;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufEnumFieldElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufImportElement;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

final class HbufSqlEnums {
    private HbufSqlEnums() {
    }

    static Map<String, PsiNamedElement> visibleTypes(HbufFile file) {
        Map<String, PsiNamedElement> types = new LinkedHashMap<>();
        addTypes(file, types);
        var source = file.getVirtualFile();
        var directory = source == null ? null : source.getParent();
        if (directory != null) {
            var manager = PsiManager.getInstance(file.getProject());
            for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(file, HbufImportElement.class)) {
                String path = unquote(declaration.getString().getText());
                var imported = directory.findFileByRelativePath(path);
                if (imported != null && manager.findFile(imported) instanceof HbufFile importedFile) {
                    addTypes(importedFile, types);
                }
            }
        }
        return types;
    }

    private static void addTypes(HbufFile file, Map<String, PsiNamedElement> types) {
        for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(file, PsiNamedElement.class)) {
            if (declaration instanceof HbufDataElement || declaration instanceof HbufEnumElement) {
                types.putIfAbsent(declaration.getName(), declaration);
            }
        }
    }

    static String describe(HbufEnumElement enumeration) {
        String source = enumeration.getContainingFile().getText();
        return enumeration.getFields().stream()
                .map(member -> member.getId().getText() + "=" + meaning(source, member))
                .collect(Collectors.joining(", "));
    }

    private static String meaning(String source, HbufEnumFieldElement member) {
        var range = member.getTextRange();
        String leading = leadingComment(source, range.getStartOffset());
        if (!leading.isEmpty()) {
            return leading;
        }
        int end = range.getEndOffset();
        int newline = source.indexOf('\n', end);
        String trailing = source.substring(end, newline < 0 ? source.length() : newline).stripLeading();
        if (trailing.startsWith("//") && !trailing.substring(2).isBlank()) {
            return trailing.substring(2).strip();
        }
        for (var annotation : PsiTreeUtil.findChildrenOfAnyType(member, HbufAnnotationElement.class)) {
            if ("lang".equals(annotation.getName())) {
                for (var field : annotation.getFields()) {
                    if ("zhCn".equals(field.getName())) {
                        for (String value : field.getValues()) {
                            String label = unquote(value).strip();
                            if (!label.isEmpty()) {
                                return label;
                            }
                        }
                    }
                }
            }
        }
        return member.getName();
    }

    private static String leadingComment(String source, int offset) {
        int start = source.lastIndexOf('\n', offset - 1) + 1;
        if (!source.substring(start, offset).isBlank()) {
            return "";
        }
        var lines = new ArrayDeque<String>();
        while (start > 0) {
            int previous = source.lastIndexOf('\n', start - 2) + 1;
            String line = source.substring(previous, start - 1).strip();
            if (!line.startsWith("//")) {
                break;
            }
            String comment = line.substring(2).strip();
            if (!comment.isEmpty()) {
                lines.addFirst(comment);
            }
            start = previous;
        }
        return String.join(" ", lines);
    }

    private static String unquote(String text) {
        return StringUtil.unescapeStringCharacters(StringUtil.unquoteString(text));
    }
}
