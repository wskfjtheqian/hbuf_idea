package com.hbuf.idea.language.generator;

import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufImportElement;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.util.PsiTreeUtil;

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
                .map(member -> {
                    String meaning = HbufUtil.getEnumFieldDescription(source, member);
                    return member.getId().getText() + "=" + (meaning.isEmpty() ? member.getName() : meaning);
                })
                .collect(Collectors.joining(", "));
    }

    private static String unquote(String text) {
        return StringUtil.unescapeStringCharacters(StringUtil.unquoteString(text));
    }
}
