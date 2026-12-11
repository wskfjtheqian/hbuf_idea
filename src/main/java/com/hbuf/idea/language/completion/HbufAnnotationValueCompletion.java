package com.hbuf.idea.language.completion;

import com.hbuf.idea.language.HbufIcons;
import com.hbuf.idea.language.psi.HbufEnumFieldElement;
import com.hbuf.idea.language.psi.HbufStringElement;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.InsertionContext;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

final class HbufAnnotationValueCompletion extends CompletionProvider<CompletionParameters> {
    private enum Kind { FORMAT, POWER, BIND, TABLE }

    @Override
    protected void addCompletions(@NotNull CompletionParameters parameters, @NotNull ProcessingContext context,
                                  @NotNull CompletionResultSet resultSet) {
        var literal = PsiTreeUtil.getParentOfType(parameters.getPosition(), HbufStringElement.class, false);
        Kind kind = kindOf(literal);
        if (kind == null) {
            return;
        }

        int start = literal.getTextRange().getStartOffset() + 1;
        int caret = parameters.getOffset();
        CharSequence text = parameters.getEditor().getDocument().getImmutableCharSequence();
        if (caret < start || caret > text.length()) {
            return;
        }
        String prefix = text.subSequence(start, caret).toString();
        if (prefix.indexOf('"') >= 0 || prefix.indexOf('\'') >= 0) {
            return;
        }
        var result = resultSet.withPrefixMatcher(prefix);
        if (prefix.isEmpty() && kind != Kind.TABLE) {
            result.restartCompletionOnAnyPrefixChange();
        }
        var project = literal.getProject();
        int dot = prefix.indexOf('.');
        String owner = dot < 0 ? null : prefix.substring(0, dot);
        switch (kind) {
            case TABLE -> HbufUtil.findData(project).forEach(data -> {
                String name = data.getName();
                if (name != null && result.getPrefixMatcher().prefixMatches(name)) {
                    result.addElement(lookup(data, name, HbufIcons.DATA));
                }
            });
            case BIND -> {
                var servers = owner == null ? HbufUtil.findServer(project) : HbufUtil.findServer(project, owner);
                for (var server : servers) {
                    String name = server.getName();
                    addOwner(result, server, name, owner, HbufIcons.SERVER, false);
                    if (owner != null || !prefix.isEmpty()) {
                        for (var method : server.getFuncts()) {
                            addMember(result, method.getIdentName(), name, owner, HbufIcons.FUNC, false, null);
                        }
                    }
                }
            }
            case FORMAT, POWER -> {
                var enums = owner == null ? HbufUtil.findEnum(project) : HbufUtil.findEnum(project, owner);
                for (var declaration : enums) {
                    String name = declaration.getName();
                    boolean preferred = kind == Kind.FORMAT ? "ErrorCode".equals(name)
                            : "AdminPower".equals(name) || "Power".equals(name);
                    addOwner(result, declaration, name, owner, HbufIcons.ENUM, preferred);
                    if (owner != null || !prefix.isEmpty() || preferred) {
                        for (var member : declaration.getFields()) {
                            addMember(result, member.getIdentName(), name, owner, HbufIcons.FIELD, preferred, member);
                        }
                    }
                }
            }
        }
        result.stopHere();
    }

    static boolean isQualifiedValue(PsiElement position) {
        Kind kind = kindOf(PsiTreeUtil.getParentOfType(position, HbufStringElement.class, false));
        return kind != null && kind != Kind.TABLE;
    }

    private static @Nullable Kind kindOf(@Nullable HbufStringElement literal) {
        if (HbufUtil.checkAnnotationValue(literal, "verify", "format")) {
            return Kind.FORMAT;
        }
        if (HbufUtil.checkAnnotationValue(literal, "tag", "power")) {
            return Kind.POWER;
        }
        if (HbufUtil.checkAnnotationValue(literal, "bind", "value")) {
            return Kind.BIND;
        }
        return HbufUtil.checkAnnotationValue(literal, "db", "table") ? Kind.TABLE : null;
    }

    private static void addOwner(CompletionResultSet result, PsiNamedElement element, @Nullable String name,
                                 @Nullable String owner, Icon icon, boolean preferred) {
        if (name == null || owner != null || !result.getPrefixMatcher().prefixMatches(name)) {
            return;
        }
        var item = lookup(element, name + ".", icon).withInsertHandler((context, lookup) -> {
            replaceRemainingName(context);
            if (context.getCompletionChar() == '.') {
                context.setAddCompletionChar(false);
            }
            AutoPopupController.getInstance(context.getProject()).scheduleAutoPopup(context.getEditor());
        });
        result.addElement(PrioritizedLookupElement.withPriority(item, preferred ? 2 : 1));
    }

    private static void addMember(CompletionResultSet result, PsiNamedElement member, @Nullable String ownerName,
                                  @Nullable String typedOwner, Icon icon, boolean preferred,
                                  @Nullable HbufEnumFieldElement enumField) {
        String name = member.getName();
        if (name == null || ownerName == null) {
            return;
        }
        String qualified = ownerName + "." + name;
        var matcher = result.getPrefixMatcher();
        if (!matcher.prefixMatches(qualified) && (typedOwner != null || !matcher.prefixMatches(name))) {
            return;
        }
        var item = lookup(member, qualified, icon);
        if (typedOwner == null) {
            item = item.withLookupString(name);
        } else {
            item = item.withPresentableText(name).withTypeText(ownerName + " · " + member.getContainingFile().getName());
        }
        if (enumField != null) {
            var source = enumField.getContainingFile().getViewProvider().getContents();
            String label = HbufUtil.getEnumFieldDescription(source, enumField);
            item = item.withTailText(" = " + enumField.getId().getText() + (label.isEmpty() ? "" : "  " + label), true);
        }
        result.addElement(PrioritizedLookupElement.withPriority(item, preferred ? 1 : 0));
    }

    private static LookupElementBuilder lookup(PsiNamedElement element, String value, Icon icon) {
        return LookupElementBuilder.create(element, value)
                .withIcon(icon).withTypeText(element.getContainingFile().getName())
                .withInsertHandler((context, item) -> replaceRemainingName(context));
    }

    private static void replaceRemainingName(InsertionContext context) {
        int start = context.getTailOffset();
        int end = start;
        CharSequence text = context.getDocument().getCharsSequence();
        while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end))
                || text.charAt(end) == '_' || text.charAt(end) == '.')) {
            end++;
        }
        if (end > start) {
            context.getDocument().deleteString(start, end);
        }
    }
}
