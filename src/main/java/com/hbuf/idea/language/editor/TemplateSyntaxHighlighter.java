package com.hbuf.idea.language.editor;

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;

import java.util.Set;
import java.util.regex.Pattern;

final class TemplateSyntaxHighlighter {
    private static final String IDENTIFIER = "[A-Za-z_]\\w*";
    private static final String REFERENCE = IDENTIFIER + "(?:\\." + IDENTIFIER + ")*";
    private static final Pattern TOKEN = Pattern.compile(
            "#\\[\\[|#\\*|##|#(?:\\{(?<formal>" + IDENTIFIER + ")\\}|(?<directive>" + IDENTIFIER + "))"
                    + "|\\$!?(?:\\{" + REFERENCE + "\\}?|" + REFERENCE + ")");
    private static final Set<String> DIRECTIVES = Set.of(
            "if", "elseif", "else", "end", "foreach", "set", "break", "stop", "macro", "define",
            "include", "parse", "evaluate");

    private TemplateSyntaxHighlighter() {
    }

    @FunctionalInterface
    interface HighlightConsumer {
        void accept(int start, int end, TextAttributesKey attributes);
    }

    static void highlight(CharSequence text, HighlightConsumer consumer) {
        String source = text.toString();
        var matcher = TOKEN.matcher(source);
        int next = 0;
        while (next < source.length() && matcher.find(next)) {
            int start = matcher.start();
            next = matcher.end();
            if (isEscaped(source, start)) {
                continue;
            }
            switch (matcher.group()) {
                case "#[[" -> next = throughDelimiter(source, next, "]]#");
                case "#*" -> {
                    next = throughDelimiter(source, next, "*#");
                    consumer.accept(start, next, DefaultLanguageHighlighterColors.BLOCK_COMMENT);
                }
                case "##" -> {
                    while (next < source.length() && source.charAt(next) != '\n' && source.charAt(next) != '\r') {
                        next++;
                    }
                    consumer.accept(start, next, DefaultLanguageHighlighterColors.LINE_COMMENT);
                }
                default -> {
                    if (source.charAt(start) == '$') {
                        consumer.accept(start, next, DefaultLanguageHighlighterColors.STATIC_FIELD);
                    } else {
                        String directive = matcher.group("directive");
                        if (directive == null) {
                            directive = matcher.group("formal");
                        }
                        if (DIRECTIVES.contains(directive) || followedByArguments(source, next)) {
                            consumer.accept(start, next, DefaultLanguageHighlighterColors.KEYWORD);
                        }
                    }
                }
            }
        }
    }

    private static boolean isEscaped(String text, int offset) {
        int start = offset;
        while (start > 0 && text.charAt(start - 1) == '\\') {
            start--;
        }
        return (offset - start) % 2 != 0;
    }

    private static int throughDelimiter(String text, int start, String delimiter) {
        int end = text.indexOf(delimiter, start);
        return end < 0 ? text.length() : end + delimiter.length();
    }

    private static boolean followedByArguments(String text, int start) {
        int offset = start;
        while (offset < text.length() && Character.isWhitespace(text.charAt(offset))) {
            offset++;
        }
        return offset < text.length() && text.charAt(offset) == '(';
    }
}
