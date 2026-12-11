package com.hbuf.idea.language.reference;

import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiPolyVariantReferenceBase;
import com.intellij.psi.ResolveResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class EnumPsiReference extends PsiPolyVariantReferenceBase<PsiElement> {
    private final String name;
    private final String enumName;

    public EnumPsiReference(PsiElement element, TextRange range, @Nullable String enumName) {
        super(element, range);
        name = range.substring(element.getText());
        this.enumName = enumName;
    }

    @Override
    public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
        if (enumName == null) {
            return HbufUtil.findEnum(getElement().getProject(), name).stream()
                    .map(HbufEnumElement::getIdentName)
                    .map(PsiElementResolveResult::new)
                    .toArray(ResolveResult[]::new);
        }
        return HbufUtil.findEnum(getElement().getProject(), enumName).stream()
                .flatMap(declaration -> declaration.getFields().stream())
                .filter(field -> name.equals(field.getName()))
                .map(field -> new PsiElementResolveResult(field.getIdentName()))
                .toArray(ResolveResult[]::new);
    }
}
