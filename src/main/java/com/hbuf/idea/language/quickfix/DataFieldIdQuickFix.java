package com.hbuf.idea.language.quickfix;

import com.hbuf.idea.language.psi.HbufDataFieldElement;
import com.hbuf.idea.language.psi.HbufElementFactory;
import com.hbuf.idea.language.psi.HbufIdElement;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.codeInsight.intention.impl.BaseIntentionAction;
import com.intellij.codeInspection.util.IntentionFamilyName;
import com.intellij.codeInspection.util.IntentionName;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;

import java.util.BitSet;

public class DataFieldIdQuickFix extends BaseIntentionAction {
    private static final int MAX_ID = 0xFFFF;
    private final HbufIdElement element;

    public DataFieldIdQuickFix(HbufIdElement element) {
        this.element = element;
    }

    @Override
    public @NotNull
    @IntentionFamilyName String getFamilyName() {
        return "Field Id repeat";
    }

    @Override
    public @IntentionName
    @NotNull String getText() {
        return "Automatic correction ID";
    }

    @Override
    public boolean isAvailable(@NotNull Project project, Editor editor, PsiFile psiFile) {
        return findReplacement(psiFile) != 0;
    }


    @Override
    public void invoke(@NotNull final Project project, final Editor editor, PsiFile file) throws IncorrectOperationException {
        WriteCommandAction.writeCommandAction(project, file).run(() -> {
            int replacement = findReplacement(file);
            if (replacement != 0) {
                element.replace(HbufElementFactory.createId(project, replacement));
            }
        });
    }

    private int findReplacement(PsiFile file) {
        if (!element.isValid() || element.getContainingFile() != file
                || !(element.getParent() instanceof HbufDataFieldElement currentField)) {
            return 0;
        }

        var data = HbufUtil.getDataByChild(currentField);
        if (data == null) {
            return 0;
        }
        long currentId = element.getId();
        boolean duplicate = false;
        BitSet occupied = new BitSet();
        for (HbufDataFieldElement field : data.getFields()) {
            if (field != currentField) {
                long id = field.getNumber();
                duplicate |= id == currentId;
                if (id >= 1 && id <= MAX_ID) {
                    occupied.set((int) id);
                }
            }
        }

        int replacement = occupied.nextClearBit(1);
        return duplicate && replacement <= MAX_ID ? replacement : 0;
    }
}
