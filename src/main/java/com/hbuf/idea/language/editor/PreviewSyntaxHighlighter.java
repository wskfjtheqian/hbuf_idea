package com.hbuf.idea.language.editor;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.PlainSyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;

import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.Font;

final class PreviewSyntaxHighlighter {
    private PreviewSyntaxHighlighter() {
    }

    static void highlight(DefaultStyledDocument document, int offset, String content, String language,
                          EditorColorsScheme scheme, @Nullable Project project) {
        var fileType = FileTypeManager.getInstance().getFileTypeByExtension(language);
        SyntaxHighlighter highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(fileType, project, null);
        if (highlighter == null || highlighter instanceof PlainSyntaxHighlighter) {
            PreviewFallbackHighlighter.highlight(document, offset, content, language, scheme);
            return;
        }

        Lexer lexer = highlighter.getHighlightingLexer();
        lexer.start(content);
        while (lexer.getTokenType() != null) {
            TextAttributes attributes = null;
            for (TextAttributesKey key : highlighter.getTokenHighlights(lexer.getTokenType())) {
                TextAttributes tokenAttributes = scheme.getAttributes(key);
                if (tokenAttributes != null) {
                    attributes = attributes == null ? tokenAttributes : TextAttributes.merge(attributes, tokenAttributes);
                }
            }
            applyStyle(document, offset + lexer.getTokenStart(), lexer.getTokenEnd() - lexer.getTokenStart(), attributes);
            lexer.advance();
        }
    }

    static void applyStyle(DefaultStyledDocument document, int start, int length, @Nullable TextAttributes attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return;
        }
        SimpleAttributeSet style = new SimpleAttributeSet();
        if (attributes.getForegroundColor() != null) {
            StyleConstants.setForeground(style, attributes.getForegroundColor());
        }
        if (attributes.getBackgroundColor() != null) {
            StyleConstants.setBackground(style, attributes.getBackgroundColor());
        }
        StyleConstants.setBold(style, (attributes.getFontType() & Font.BOLD) != 0);
        StyleConstants.setItalic(style, (attributes.getFontType() & Font.ITALIC) != 0);
        document.setCharacterAttributes(start, length, style, false);
    }
}
