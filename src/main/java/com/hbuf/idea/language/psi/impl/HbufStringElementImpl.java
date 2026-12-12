package com.hbuf.idea.language.psi.impl;

import com.hbuf.idea.language.psi.HbufAnnotationReferenceKind;
import com.hbuf.idea.language.psi.HbufElementFactory;
import com.hbuf.idea.language.psi.HbufImportElement;
import com.hbuf.idea.language.psi.HbufStringElement;
import com.hbuf.idea.language.reference.DataPsiReference;
import com.hbuf.idea.language.reference.EnumPsiReference;
import com.hbuf.idea.language.reference.ServerMethodPsiReference;
import com.hbuf.idea.language.reference.ServerPsiReference;
import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.LiteralTextEscaper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.PsiReference;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

public class HbufStringElementImpl extends ASTWrapperPsiElement implements HbufStringElement {
    private static final String IDENTIFIER = "[\\p{L}][A-Za-z_0-9]*";
    private static final Pattern NAME = Pattern.compile(IDENTIFIER);
    private static final Pattern QUALIFIED_NAME = Pattern.compile("(" + IDENTIFIER + ")\\.(" + IDENTIFIER + ")");

    public HbufStringElementImpl(@NotNull ASTNode node) {
        super(node);
    }

    @Override
    public @Nullable PsiReference getReference() {
        if (getTextLength() <= 2 || HbufAnnotationReferenceKind.of(this) != HbufAnnotationReferenceKind.TABLE
                || !NAME.matcher(getText()).region(1, getTextLength() - 1).matches()) {
            return super.getReference();
        }

        return new DataPsiReference(this, TextRange.create(1, getTextLength() - 1)) {
            @Override
            public PsiElement handleElementRename(@NotNull String newName) {
                return replaceReferenceName(getRangeInElement(), newName);
            }
        };
    }

    @Override
    public PsiReference @NotNull [] getReferences() {
        if (getTextLength() <= 2) {
            return super.getReferences();
        }
        var kind = HbufAnnotationReferenceKind.of(this);
        if (kind == null || kind == HbufAnnotationReferenceKind.TABLE) {
            return super.getReferences();
        }
        String text = getText();
        var qualified = QUALIFIED_NAME.matcher(text).region(1, text.length() - 1);
        if (!qualified.matches()) {
            return PsiReference.EMPTY_ARRAY;
        }

        var ownerRange = TextRange.create(qualified.start(1), qualified.end(1));
        var memberRange = TextRange.create(qualified.start(2), qualified.end(2));
        String ownerName = qualified.group(1);
        if (kind != HbufAnnotationReferenceKind.BIND) {
            return new PsiReference[]{enumReference(ownerRange, null), enumReference(memberRange, ownerName)};
        }
        return new PsiReference[]{
                new ServerPsiReference(this, ownerRange) {
                    @Override
                    public PsiElement handleElementRename(@NotNull String newName) {
                        return replaceReferenceName(getRangeInElement(), newName);
                    }
                },
                new ServerMethodPsiReference(this, memberRange, ownerName) {
                    @Override
                    public PsiElement handleElementRename(@NotNull String newName) {
                        return replaceReferenceName(getRangeInElement(), newName);
                    }
                }
        };
    }

    private PsiReference enumReference(TextRange range, @Nullable String enumName) {
        return new EnumPsiReference(this, range, enumName) {
            @Override
            public PsiElement handleElementRename(@NotNull String newName) {
                return replaceReferenceName(getRangeInElement(), newName);
            }
        };
    }

    private PsiElement replaceReferenceName(TextRange range, String newName) {
        String text = getText();
        String literal = text.substring(0, range.getStartOffset()) + newName + text.substring(range.getEndOffset());
        var file = HbufElementFactory.createFile(getProject(), "import " + literal);
        return replace(((HbufImportElement) file.getFirstChild()).getString());
    }

    @Override
    public boolean isValidHost() {
        return true;
    }

    @Override
    public PsiLanguageInjectionHost updateText(@NotNull String s) {
        return this;
    }

    @Override
    public @NotNull LiteralTextEscaper<? extends PsiLanguageInjectionHost> createLiteralTextEscaper() {
        return new LiteralTextEscaper<HbufStringElementImpl>(this) {

            @Override
            public boolean decode(@NotNull TextRange rangeInsideHost, @NotNull StringBuilder outChars) {
                outChars.append(myHost.getText().substring(rangeInsideHost.getStartOffset(), rangeInsideHost.getEndOffset()));
                return true;
            }

            @Override
            public int getOffsetInHost(int offsetInDecoded, @NotNull TextRange rangeInsideHost) {
                return rangeInsideHost.getStartOffset() + offsetInDecoded;
            }

            @Override
            public boolean isOneLine() {
                return false;
            }
        };
    }


}
