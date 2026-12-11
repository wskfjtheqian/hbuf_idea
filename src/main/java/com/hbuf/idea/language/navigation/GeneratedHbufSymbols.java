package com.hbuf.idea.language.navigation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class GeneratedHbufSymbols {
    enum Kind { DATA, ENUM, SERVER }

    record Symbol(String owner, String name) {}

    private static final String IDENTIFIER = "[\\p{L}_][\\p{L}\\p{N}_]*";
    private static final String NAME = "(" + IDENTIFIER + ")";
    private static final String INDENT = "^([ \\t]+)";

    private static final Pattern GO_DATA = block("type\\h+" + NAME + "\\h+struct");
    private static final Pattern GO_SERVER = block("type\\h+" + NAME + "\\h+interface");
    private static final Pattern GO_ENUM = line("type\\h+" + NAME + "\\h+int32\\b");
    private static final Pattern GO_ENUM_VALUE = line("const\\h+" + NAME + "\\h+" + NAME + "\\h*=");
    private static final Pattern GO_FIELD = member("(\\p{Lu}[\\p{L}\\p{N}_]*)\\h+(?=[\\p{L}_*\\[])");

    private static final Pattern TS_CLASS = block("export\\h+class\\h+" + NAME + "[^\\r\\n{]*");
    private static final Pattern TS_SERVER = block("export\\h+interface\\h+" + NAME + "[^\\r\\n{]*");
    private static final Pattern TS_FIELD = member(NAME + "\\??\\h*:");
    private static final Pattern TS_ENUM_VALUE = member("public\\h+static\\h+readonly\\h+" + NAME
            + "\\h*=\\h*new\\h+" + NAME + "\\h*\\(");

    private static final Pattern METHOD = member(NAME + "\\h*\\(");
    private static final Pattern FIRST_INDENT = Pattern.compile(INDENT + "(?=\\S)", Pattern.MULTILINE);

    private GeneratedHbufSymbols() {}

    static Map<Symbol, List<Integer>> read(CharSequence text, Kind kind, boolean go) {
        if (go && kind == Kind.ENUM) {
            return readGoEnum(text);
        }

        Pattern declarations = switch (kind) {
            case DATA -> go ? GO_DATA : TS_CLASS;
            case ENUM -> TS_CLASS;
            case SERVER -> go ? GO_SERVER : TS_SERVER;
        };
        Pattern members = switch (kind) {
            case DATA -> go ? GO_FIELD : TS_FIELD;
            case ENUM -> TS_ENUM_VALUE;
            case SERVER -> METHOD;
        };

        Map<Symbol, List<Integer>> symbols = new LinkedHashMap<>();
        Matcher declaration = declarations.matcher(text);
        while (declaration.find()) {
            String owner = declaration.group(1);
            add(symbols, null, owner, declaration.start(1));
            if (declaration.start(2) < 0) {
                continue;
            }

            int bodyStart = declaration.start(2);
            int bodyEnd = declaration.end(2);
            Matcher indentation = FIRST_INDENT.matcher(text).region(bodyStart, bodyEnd);
            if (!indentation.find()) {
                continue;
            }

            String memberIndent = indentation.group(1);
            Matcher member = members.matcher(text).region(bodyStart, bodyEnd);
            while (member.find()) {
                String name = member.group(2);
                if (!memberIndent.equals(member.group(1))
                        || (kind == Kind.ENUM && !owner.equals(member.group(3)))
                        || (go && kind == Kind.SERVER && "Init".equals(name))) {
                    continue;
                }
                add(symbols, owner, name, member.start(2));
            }
        }
        return symbols;
    }

    private static Map<Symbol, List<Integer>> readGoEnum(CharSequence text) {
        Map<Symbol, List<Integer>> symbols = new LinkedHashMap<>();
        Matcher declaration = GO_ENUM.matcher(text);
        while (declaration.find()) {
            add(symbols, null, declaration.group(1), declaration.start(1));
        }

        Matcher constant = GO_ENUM_VALUE.matcher(text);
        while (constant.find()) {
            String owner = constant.group(2);
            if (symbols.containsKey(new Symbol(null, owner))) {
                add(symbols, owner, constant.group(1), constant.start(1));
            }
        }
        return symbols;
    }

    private static void add(Map<Symbol, List<Integer>> symbols, String owner, String name, int offset) {
        symbols.computeIfAbsent(new Symbol(owner, name), ignored -> new ArrayList<>()).add(offset);
    }

    private static Pattern block(String declaration) {
        // Generated top-level declarations close at column zero.
        return Pattern.compile("^" + declaration + "\\h*\\{\\h*(?:\\}|\\R(.*?)^\\})",
                Pattern.MULTILINE | Pattern.DOTALL);
    }

    private static Pattern line(String declaration) {
        return Pattern.compile("^" + declaration, Pattern.MULTILINE);
    }

    private static Pattern member(String declaration) {
        return Pattern.compile(INDENT + declaration, Pattern.MULTILINE);
    }
}
