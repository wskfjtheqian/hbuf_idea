package com.hbuf.idea.language.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class HbufSqlMerger {
    private static final Pattern TOKEN = Pattern.compile(
            "\\s+|--(?=\\s|$)[^\\r\\n]*|#[^\\r\\n]*|/\\*.*?\\*/|"
                    + "'(?:''|\\\\.|[^'\\\\])*'|\"(?:\"\"|\\\\.|[^\"\\\\])*\"|`(?:``|[^`])*`|"
                    + "[\\p{L}\\p{N}_$]+|.", Pattern.DOTALL);

    private record Table(String schema, String name, List<String> definition, boolean temporary) {
        boolean sameName(Table other) {
            return name.equals(other.name) && (schema.isEmpty() || other.schema.isEmpty() || schema.equals(other.schema));
        }

        String displayName() {
            return schema.isEmpty() ? name : schema + '.' + name;
        }
    }

    private HbufSqlMerger() {
    }

    static CodeMerge merge(String existing, String generated, String targetPath) {
        var incoming = tables(generated);
        if (incoming.size() != 1) {
            throw new IllegalArgumentException("Expected one generated CREATE TABLE for " + targetPath + '.');
        }
        var wanted = incoming.get(0);
        boolean alreadyPresent = false;
        for (var current : tables(existing)) {
            if (current.sameName(wanted)) {
                if (current.temporary() != wanted.temporary() || !current.definition().equals(wanted.definition())) {
                    throw new IllegalArgumentException("Table " + wanted.displayName() + " in " + targetPath
                            + " has a different definition. Review the schema or create a migration.");
                }
                alreadyPresent = true;
            }
        }
        if (alreadyPresent) {
            return new CodeMerge(List.of(), List.of(wanted.displayName() + " (table already defined)"));
        }
        String prefix = existing.isEmpty() || existing.endsWith("\n") ? "" : "\n";
        return new CodeMerge(List.of(new CodeMerge.Change(existing.length(), prefix + generated)), List.of());
    }

    private static List<Table> tables(String text) {
        List<String> tokens = TOKEN.matcher(text).results().map(match -> match.group())
                .filter(token -> !token.isBlank() && !token.startsWith("--")
                        && !token.startsWith("#") && !token.startsWith("/*"))
                .map(token -> token.startsWith("'") || token.startsWith("\"") || token.startsWith("`")
                        ? token : token.toLowerCase(Locale.ROOT)).toList();
        var tables = new ArrayList<Table>();
        for (int index = 0; index < tokens.size(); index++) {
            if (!at(tokens, index, "create")) {
                continue;
            }
            boolean temporary = at(tokens, index + 1, "temporary");
            int next = index + (temporary ? 2 : 1);
            if (!at(tokens, next, "table")) {
                continue;
            }
            next++;
            if (at(tokens, next, "if") && at(tokens, next + 1, "not") && at(tokens, next + 2, "exists")) {
                next += 3;
            }
            if (next >= tokens.size()) {
                continue;
            }
            String schema = "";
            String name = tableName(tokens.get(next++));
            if (at(tokens, next, ".") && next + 1 < tokens.size()) {
                schema = name;
                name = tableName(tokens.get(next + 1));
                next += 2;
            }
            int end = next;
            while (end < tokens.size() && !at(tokens, end, ";")) {
                end++;
            }
            tables.add(new Table(schema, name, tokens.subList(next, end), temporary));
            index = end;
        }
        return tables;
    }

    private static boolean at(List<String> tokens, int index, String text) {
        return index < tokens.size() && text.equals(tokens.get(index));
    }

    private static String tableName(String token) {
        if (token.length() >= 2 && (token.startsWith("`") || token.startsWith("\""))) {
            String quote = token.substring(0, 1);
            token = token.substring(1, token.length() - 1).replace(quote + quote, quote);
        }
        return token.toLowerCase(Locale.ROOT);
    }
}
