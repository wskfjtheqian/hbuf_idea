package com.hbuf.idea.language.editor;

import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.TextAttributesKey;

import javax.swing.text.DefaultStyledDocument;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.BLOCK_COMMENT;
import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.KEYWORD;
import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.LINE_COMMENT;
import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.MARKUP_ATTRIBUTE;
import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.MARKUP_TAG;
import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.NUMBER;
import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.STRING;

final class PreviewFallbackHighlighter {
    private static final String DOUBLE_QUOTED = "\"(?:\\\\[^\\r\\n]|[^\"\\\\\\r\\n])*+\"";
    private static final String SINGLE_QUOTED = "'(?:\\\\[^\\r\\n]|[^'\\\\\\r\\n])*+'";
    private static final String RAW_QUOTED = "`[^`]*+`";
    private static final String TEMPLATE_QUOTED = "`(?:\\\\[\\s\\S]|[^`\\\\])*+`";
    private static final String SQL_QUOTED = "'(?:''|\\\\[^\\r\\n]|[^'\\\\])*+'";
    private static final String BLOCK = "/\\*[\\s\\S]*?(?:\\*/|\\z)";
    private static final String NUMERIC =
            "(?:0[xX][\\da-fA-F_]++|0[bB][01_]++|0[oO][0-7_]++|\\d[\\d_]*+(?:\\.[\\d_]++)?(?:[eE][+-]?\\d[\\d_]*+)?)";
    private static final String WORD = "[\\p{L}_$][\\p{L}\\p{N}_$]*+";

    private static final String CODE_LINE_COMMENT = "//[^\\r\\n]*";
    private static final String CODE_STRINGS = DOUBLE_QUOTED + "|" + SINGLE_QUOTED + "|";
    private static final Syntax GO = new Syntax(tokens(CODE_LINE_COMMENT, CODE_STRINGS + RAW_QUOTED), Set.of(
            "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for", "func",
            "go", "goto", "if", "import", "interface", "map", "package", "range", "return", "select", "struct",
            "switch", "type", "var", "true", "false", "nil"
    ), false);
    private static final Syntax TYPESCRIPT = new Syntax(tokens(CODE_LINE_COMMENT, CODE_STRINGS + TEMPLATE_QUOTED), Set.of(
            "abstract", "any", "as", "async", "await", "bigint", "boolean", "break", "case", "catch", "class",
            "const", "continue", "debugger", "declare", "default", "delete", "do", "else", "enum", "export", "extends",
            "false", "finally", "for", "from", "function", "get", "if", "implements", "import", "in", "infer",
            "instanceof", "interface", "keyof", "let", "namespace", "never", "new", "null", "number", "of", "private",
            "protected", "public", "readonly", "return", "satisfies", "set", "static", "string", "super", "switch",
            "symbol", "this", "throw", "true", "try", "type", "typeof", "undefined", "unknown", "var", "void",
            "while", "with", "yield"
    ), false);
    private static final Syntax SQL = new Syntax(tokens("--[^\\r\\n]*|#[^\\r\\n]*", SQL_QUOTED + "|" + DOUBLE_QUOTED
            + "|" + RAW_QUOTED), Set.of(
            "add", "alter", "and", "as", "asc", "bigint", "blob", "boolean", "by", "case", "check", "column",
            "comment", "constraint", "create", "decimal", "default", "delete", "desc", "distinct", "double",
            "drop", "else", "end", "exists", "false", "float", "foreign", "from", "group", "having", "if", "in",
            "index", "inner", "insert", "int", "int8", "into", "is", "join", "key", "left", "like", "limit", "not",
            "null", "offset", "on", "or", "order", "primary", "references", "right", "select", "set", "table", "text",
            "then", "timestamp", "tinyint", "true", "union", "unique", "update", "values", "varchar", "when", "where"
    ), true);
    private static final Syntax JSON = new Syntax(tokens(null, DOUBLE_QUOTED), Set.of("true", "false", "null"), false);

    private static final Pattern VUE_SCRIPT = Pattern.compile("<script\\b[^>]*>([\\s\\S]*?)</script\\s*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKUP_TOKENS = Pattern.compile("(?<block><!--[\\s\\S]*?(?:-->|\\z))"
            + "|(?<tag></?[\\p{L}][\\p{L}\\p{N}_.:-]*)"
            + "|(?<attribute>(?<![\\p{L}\\p{N}_.:@#-])[\\p{L}:@#][\\p{L}\\p{N}_.:@#-]*+(?=\\s*=))"
            + "|(?<string>" + DOUBLE_QUOTED + "|" + SINGLE_QUOTED + ")");

    private record Syntax(Pattern pattern, Set<String> keywords, boolean ignoreCase) {
    }

    private PreviewFallbackHighlighter() {
    }

    static void highlight(DefaultStyledDocument document, int offset, String content, String language,
                          EditorColorsScheme scheme) {
        if ("vue".equals(language)) {
            Matcher script = VUE_SCRIPT.matcher(content);
            int position = 0;
            while (script.find()) {
                highlightMarkup(document, offset, content, position, script.start(1), scheme);
                highlightCode(document, offset, content, script.start(1), script.end(1), TYPESCRIPT, scheme);
                position = script.end(1);
            }
            highlightMarkup(document, offset, content, position, content.length(), scheme);
            return;
        }

        Syntax syntax = switch (language) {
            case "go" -> GO;
            case "sql" -> SQL;
            case "ts" -> TYPESCRIPT;
            case "json" -> JSON;
            default -> null;
        };
        if (syntax != null) {
            highlightCode(document, offset, content, 0, content.length(), syntax, scheme);
        }
    }

    private static Pattern tokens(String lineComment, String string) {
        String comments = lineComment == null ? "" : "(?<line>" + lineComment + ")|(?<block>" + BLOCK + ")|";
        return Pattern.compile(comments + "(?<string>" + string + ")|(?<number>" + NUMERIC + ")|(?<word>" + WORD + ")");
    }

    private static void highlightCode(DefaultStyledDocument document, int offset, String content, int start, int end,
                                      Syntax syntax, EditorColorsScheme scheme) {
        Matcher matcher = syntax.pattern().matcher(content).region(start, end);
        while (matcher.find()) {
            TextAttributesKey key = codeColor(matcher, syntax);
            if (key != null) {
                applyMatch(document, offset, scheme, matcher, key);
            }
        }
    }

    private static TextAttributesKey codeColor(Matcher matcher, Syntax syntax) {
        if (matcher.start("string") >= 0) {
            return STRING;
        }
        if (matcher.start("number") >= 0) {
            return NUMBER;
        }
        String word = matcher.group("word");
        if (word != null) {
            String keyword = syntax.ignoreCase() ? word.toLowerCase(Locale.ROOT) : word;
            return syntax.keywords().contains(keyword) ? KEYWORD : null;
        }
        return matcher.start("line") >= 0 ? LINE_COMMENT : BLOCK_COMMENT;
    }

    private static void highlightMarkup(DefaultStyledDocument document, int offset, String content, int start, int end,
                                        EditorColorsScheme scheme) {
        Matcher matcher = MARKUP_TOKENS.matcher(content).region(start, end);
        while (matcher.find()) {
            TextAttributesKey key;
            if (matcher.start("tag") >= 0) {
                key = MARKUP_TAG;
            } else if (matcher.start("attribute") >= 0) {
                key = MARKUP_ATTRIBUTE;
            } else if (matcher.start("string") >= 0) {
                key = STRING;
            } else {
                key = BLOCK_COMMENT;
            }
            applyMatch(document, offset, scheme, matcher, key);
        }
    }

    private static void applyMatch(DefaultStyledDocument document, int offset, EditorColorsScheme scheme, Matcher matcher,
                                   TextAttributesKey key) {
        PreviewSyntaxHighlighter.applyStyle(document, offset + matcher.start(), matcher.end() - matcher.start(),
                scheme.getAttributes(key));
    }
}
