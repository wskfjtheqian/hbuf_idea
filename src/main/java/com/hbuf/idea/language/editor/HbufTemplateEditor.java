package com.hbuf.idea.language.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.markup.HighlighterLayer;
import com.intellij.openapi.editor.markup.HighlighterTargetArea;
import com.intellij.openapi.editor.markup.RangeHighlighter;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.EditorTextField;
import org.jetbrains.annotations.NotNull;

import javax.swing.Timer;
import java.util.ArrayList;
import java.util.List;

final class HbufTemplateEditor extends EditorTextField {
    private final List<RangeHighlighter> highlights = new ArrayList<>();
    private EditorEx highlightedEditor;
    private String language = "";
    private String source = "";
    private String normalizedSource = "";
    private boolean useFallback;

    HbufTemplateEditor(Project project, Disposable lifetime) {
        super("", project, PlainTextFileType.INSTANCE);
        setOneLineMode(false);
        setDisposedWith(lifetime);
        getAccessibleContext().setAccessibleName("Velocity template");
        var timer = new Timer(125, event -> {
            EditorEx editor = getEditor(false);
            if (editor != null && !editor.isDisposed()) {
                updateHighlights(editor);
            }
        });
        timer.setRepeats(false);
        Disposer.register(lifetime, timer::stop);
        addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(@NotNull DocumentEvent event) {
                timer.restart();
            }
        });
    }

    void showTemplate(String language, String text) {
        this.language = language;
        source = text;
        normalizedSource = StringUtil.convertLineSeparators(text);
        var type = FileTypeManager.getInstance().getFileTypeByExtension(language);
        var document = EditorFactory.getInstance().createDocument(normalizedSource);
        setNewDocumentAndFileType(type, document);
        setCaretPosition(0);
    }

    String templateText() {
        String text = getText();
        if (normalizedSource.equals(text)) {
            return source;
        }
        var separator = StringUtil.detectSeparators(source);
        return separator == null ? text : StringUtil.convertLineSeparators(text, separator.getSeparatorString());
    }

    @Override
    protected @NotNull EditorEx createEditor() {
        EditorEx editor = super.createEditor();
        editor.setHorizontalScrollbarVisible(true);
        editor.setVerticalScrollbarVisible(true);
        editor.getSettings().setLineNumbersShown(true);
        editor.getSettings().setUseSoftWraps(false);
        editor.getSettings().setTabSize(4);
        editor.setBackgroundColor(editor.getColorsScheme().getDefaultBackground());
        var syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(getFileType(), getProject(), null);
        useFallback = syntax == null || syntax instanceof PlainSyntaxHighlighter;
        updateHighlights(editor);
        return editor;
    }

    private void updateHighlights(EditorEx editor) {
        var markup = editor.getMarkupModel();
        if (highlightedEditor == editor) {
            highlights.forEach(markup::removeHighlighter);
        }
        highlights.clear();
        highlightedEditor = editor;
        var text = editor.getDocument().getImmutableCharSequence();
        if (useFallback) {
            PreviewFallbackHighlighter.scan(text, language, (start, end, key) -> highlights.add(
                    markup.addRangeHighlighter(key, start, end, HighlighterLayer.ADDITIONAL_SYNTAX, HighlighterTargetArea.EXACT_RANGE)));
        }
        TemplateSyntaxHighlighter.highlight(text, (start, end, key) -> highlights.add(
                markup.addRangeHighlighter(key, start, end, HighlighterLayer.ADDITIONAL_SYNTAX + 1, HighlighterTargetArea.EXACT_RANGE)));
    }
}
