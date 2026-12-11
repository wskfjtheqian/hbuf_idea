package com.hbuf.idea.language.completion;

import com.hbuf.idea.language.psi.*;
import com.intellij.codeInsight.completion.*;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;

public class HbufCompletionContributor extends CompletionContributor {
    public HbufCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(HbufTypes.STRINGREGEXP)
                .withParent(HbufStringElement.class), new HbufAnnotationValueCompletion());

        extend(CompletionType.BASIC, PlatformPatterns.psiElement(HbufTypes.IDENT)
                        .withParent(HbufFile.class),
                new CompletionProvider<>() {
                    public void addCompletions(@NotNull CompletionParameters parameters,
                                               @NotNull ProcessingContext context,
                                               @NotNull CompletionResultSet resultSet) {
                        resultSet.addElement(LookupElementBuilder.create("package"));
                        resultSet.addElement(LookupElementBuilder.create("import"));
                        resultSet.addElement(LookupElementBuilder.create("data"));
                        resultSet.addElement(LookupElementBuilder.create("enum"));
                        resultSet.addElement(LookupElementBuilder.create("server"));
                    }
                }
        );

        extend(CompletionType.BASIC, PlatformPatterns.psiElement(HbufTypes.IDENT)
                        .withParent(HbufDataFieldsElement.class),
                new CompletionProvider<>() {
                    public void addCompletions(@NotNull CompletionParameters parameters,
                                               @NotNull ProcessingContext context,
                                               @NotNull CompletionResultSet resultSet) {
                        for (String item : HbufUtil.DataBaseType) {
                            resultSet.addElement(LookupElementBuilder.create(item));
                        }
                        for (HbufEnumElement item : HbufUtil.findEnum(parameters.getEditor().getProject())) {
                            resultSet.addElement(LookupElementBuilder.create(item.getName()));
                        }
                        for (HbufDataElement item : HbufUtil.findData(parameters.getEditor().getProject())) {
                            resultSet.addElement(LookupElementBuilder.create(item.getName()));
                        }
                    }
                }
        );

        extend(CompletionType.BASIC, PlatformPatterns.psiElement(HbufTypes.IDENT)
                        .withParent(HbufServerFuncsElement.class),
                new CompletionProvider<>() {
                    public void addCompletions(@NotNull CompletionParameters parameters,
                                               @NotNull ProcessingContext context,
                                               @NotNull CompletionResultSet resultSet) {
                        for (HbufDataElement item : HbufUtil.findData(parameters.getEditor().getProject())) {
                            resultSet.addElement(LookupElementBuilder.create(item.getName()));
                        }
                    }
                }
        );

        extend(CompletionType.BASIC, PlatformPatterns.psiElement(HbufTypes.IDENT)
                        .withParent(HbufServerFuncElement.class),
                new CompletionProvider<>() {
                    public void addCompletions(@NotNull CompletionParameters parameters,
                                               @NotNull ProcessingContext context,
                                               @NotNull CompletionResultSet resultSet) {
                        for (HbufDataElement item : HbufUtil.findData(parameters.getEditor().getProject())) {
                            resultSet.addElement(LookupElementBuilder.create(item.getName()));
                        }
                    }
                }
        );

        extend(CompletionType.BASIC, PlatformPatterns.psiElement().afterLeaf("[")
                        .and(PlatformPatterns.psiElement().beforeLeaf("]", ":")),
                new CompletionProvider<>() {
                    public void addCompletions(@NotNull CompletionParameters parameters,
                                               @NotNull ProcessingContext context,
                                               @NotNull CompletionResultSet resultSet) {
                        resultSet.addElement(LookupElementBuilder.create("db:"));
                        resultSet.addElement(LookupElementBuilder.create("ui:"));
                        resultSet.addElement(LookupElementBuilder.create("cache:"));
                        resultSet.addElement(LookupElementBuilder.create("lang:"));
                        resultSet.addElement(LookupElementBuilder.create("tag:"));
                        resultSet.addElement(LookupElementBuilder.create("format:"));
                        resultSet.addElement(LookupElementBuilder.create("verify:"));
                        resultSet.addElement(LookupElementBuilder.create("bind:"));
                        resultSet.addElement(LookupElementBuilder.create("export:"));
                        resultSet.addElement(LookupElementBuilder.create("filter:"));
                    }
                }
        );

        extend(CompletionType.BASIC, PlatformPatterns.psiElement().afterLeaf(":", ";")
                        .and(PlatformPatterns.psiElement().beforeLeaf("=", "]")).and(PlatformPatterns.psiElement()),
                new CompletionProvider<>() {
                    public void addCompletions(@NotNull CompletionParameters parameters,
                                               @NotNull ProcessingContext context,
                                               @NotNull CompletionResultSet resultSet) {
                        resultSet.addElement(LookupElementBuilder.create("table="));
                        resultSet.addElement(LookupElementBuilder.create("insert="));
                        resultSet.addElement(LookupElementBuilder.create("replace="));
                        resultSet.addElement(LookupElementBuilder.create("update="));
                        resultSet.addElement(LookupElementBuilder.create("del="));
                        resultSet.addElement(LookupElementBuilder.create("get="));
                        resultSet.addElement(LookupElementBuilder.create("list="));
                        resultSet.addElement(LookupElementBuilder.create("listAsync="));
                        resultSet.addElement(LookupElementBuilder.create("inserts="));
                        resultSet.addElement(LookupElementBuilder.create("replaces="));
                        resultSet.addElement(LookupElementBuilder.create("set="));
                        resultSet.addElement(LookupElementBuilder.create("count="));
                        resultSet.addElement(LookupElementBuilder.create("name="));
                        resultSet.addElement(LookupElementBuilder.create("schema="));
                        resultSet.addElement(LookupElementBuilder.create("where="));
                        resultSet.addElement(LookupElementBuilder.create("converter="));
                        resultSet.addElement(LookupElementBuilder.create("order="));
                        resultSet.addElement(LookupElementBuilder.create("form="));
                        resultSet.addElement(LookupElementBuilder.create("fake="));
                        resultSet.addElement(LookupElementBuilder.create("change="));

                        resultSet.addElement(LookupElementBuilder.create("reg="));
                        resultSet.addElement(LookupElementBuilder.create("max="));
                        resultSet.addElement(LookupElementBuilder.create("min="));
                        resultSet.addElement(LookupElementBuilder.create("minLen="));
                        resultSet.addElement(LookupElementBuilder.create("maxLen="));
                        resultSet.addElement(LookupElementBuilder.create("maxLine="));
                        resultSet.addElement(LookupElementBuilder.create("null="));
                        resultSet.addElement(LookupElementBuilder.create("format="));
                        resultSet.addElement(LookupElementBuilder.create("onlyRead="));
                        resultSet.addElement(LookupElementBuilder.create("digit="));
                        resultSet.addElement(LookupElementBuilder.create("tag="));
                        resultSet.addElement(LookupElementBuilder.create("toNull="));
                        resultSet.addElement(LookupElementBuilder.create("formAttr="));
                        resultSet.addElement(LookupElementBuilder.create("tableAttr="));

                        resultSet.addElement(LookupElementBuilder.create("value="));
                        resultSet.addElement(LookupElementBuilder.create("textarea="));
                        resultSet.addElement(LookupElementBuilder.create("custom="));
                    }
                }
        );


    }
}
