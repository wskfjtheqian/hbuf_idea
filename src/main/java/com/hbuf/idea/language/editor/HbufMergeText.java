package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.psi.HbufElementFactory;
import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufTypes;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.List;

final class HbufMergeText {
    private HbufMergeText() {
    }

    static HbufFile parse(Project project, String text, String description) {
        HbufFile file = HbufElementFactory.createFile(project, text);
        if (PsiTreeUtil.hasErrorElements(file)) {
            throw new IllegalArgumentException("Cannot parse " + description);
        }
        return file;
    }

    static int declarationStart(String text, PsiElement declaration) {
        int start = declaration.getTextRange().getStartOffset();
        int startOfLine = lineStart(text, start);
        if (!text.substring(startOfLine, start).isBlank()) {
            return start;
        }
        // Leading line comments are siblings of a declaration in Hbuf PSI.
        while (startOfLine > 0) {
            int previousLine = lineStart(text, startOfLine - 1);
            if (!text.substring(previousLine, startOfLine - 1).stripLeading().startsWith("//")) {
                break;
            }
            startOfLine = previousLine;
        }
        return startOfLine;
    }

    static int declarationEnd(String text, PsiElement declaration) {
        int end = declaration.getTextRange().getEndOffset();
        int nextLine = text.indexOf('\n', end);
        int lineEnd = nextLine < 0 ? text.length() : nextLine;
        return text.substring(end, lineEnd).stripLeading().startsWith("//") ? lineEnd : end;
    }

    static CodeMerge.Change appendMembers(String existing, ASTNode body, List<String> members,
                                          boolean hasExistingMembers, String description) {
        var brace = body.findChildByType(HbufTypes.RBRACE);
        if (brace == null) {
            throw new IllegalArgumentException("Cannot find the end of " + description);
        }
        int close = brace.getStartOffset();
        int lineStart = lineStart(existing, close);
        boolean closingLine = existing.substring(lineStart, close).isBlank();
        int offset = closingLine ? lineStart : close;
        String prefix = closingLine && !hasExistingMembers ? "" : "\n";
        return new CodeMerge.Change(offset, prefix + String.join("\n\n", members) + '\n');
    }

    private static int lineStart(String text, int offset) {
        return text.lastIndexOf('\n', offset - 1) + 1;
    }
}
