package com.hbuf.idea.language.completion;

import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

public final class HbufAnnotationTypedHandler extends TypedHandlerDelegate {
    @Override
    public @NotNull Result checkAutoPopup(char character, @NotNull Project project, @NotNull Editor editor,
                                          @NotNull PsiFile file) {
        if (!(file instanceof HbufFile) || (character != '=' && character != '.')) {
            return Result.CONTINUE;
        }
        int offset = editor.getCaretModel().getOffset();
        if (character == '=' || (offset > 0
                && HbufAnnotationValueCompletion.isQualifiedValue(file.findElementAt(offset - 1)))) {
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
            return Result.STOP;
        }
        return Result.CONTINUE;
    }
}
