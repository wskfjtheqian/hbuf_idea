package com.hbuf.idea.language.reference;

import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementResolveResult;
import com.intellij.psi.PsiPolyVariantReferenceBase;
import com.intellij.psi.ResolveResult;
import org.jetbrains.annotations.NotNull;

public class ServerMethodPsiReference extends PsiPolyVariantReferenceBase<PsiElement> {
    private final String serverName;
    private final String methodName;

    public ServerMethodPsiReference(PsiElement element, TextRange range, String serverName) {
        super(element, range);
        this.serverName = serverName;
        methodName = range.substring(element.getText());
    }

    @Override
    public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
        return HbufUtil.findServer(getElement().getProject(), serverName).stream()
                .flatMap(server -> server.getFuncts().stream())
                .filter(method -> methodName.equals(method.getName()))
                .map(method -> new PsiElementResolveResult(method.getIdentName()))
                .toArray(ResolveResult[]::new);
    }
}
