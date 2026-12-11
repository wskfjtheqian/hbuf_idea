package com.hbuf.idea.language.editor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

final class GoServerMerger {
    private static final String IDENTIFIER = "[\\p{L}_][\\p{L}\\p{Nd}_]*";
    private static final Pattern IDENT = Pattern.compile(IDENTIFIER);
    private static final Pattern TOKEN = Pattern.compile(
            "\\s+|//[^\\r\\n]*|/\\*.*?\\*/|`[^`]*`|\"(?:\\\\.|[^\"\\\\\r\\n])*\"|"
                    + "'(?:\\\\.|[^'\\\\\r\\n])*'|" + IDENTIFIER + "|.", Pattern.DOTALL);
    private static final Pattern VERSION = Pattern.compile("v\\d+");

    private record Token(String text, int start, int end) {
        boolean isIdentifier() {
            return IDENT.matcher(text).matches();
        }
    }

    private record Import(String alias, String path) {
        String qualifier() {
            if (!alias.isEmpty()) {
                return alias;
            }
            int lastSlash = path.lastIndexOf('/');
            String name = path.substring(lastSlash + 1);
            if (lastSlash >= 0 && VERSION.matcher(name).matches()) {
                name = path.substring(path.lastIndexOf('/', lastSlash - 1) + 1, lastSlash);
            }
            int suffix = name.indexOf('.');
            return suffix == -1 ? name : name.substring(0, suffix);
        }

        String source() {
            return (alias.isEmpty() ? "" : alias + " ") + '"' + path + '"';
        }
    }

    private record MethodKey(String receiver, String name) {
        @Override
        public String toString() {
            return receiver + "." + name;
        }
    }

    private record GoFile(String packageName, List<Import> imports, Set<String> types, Set<String> packageNames,
                          Set<MethodKey> fields, Map<MethodKey, String> methods, int bodyStart, int importsEnd) {
    }

    private GoServerMerger() {
    }

    static CodeMerge merge(String existing, String generated, List<String> siblingSources, String targetPath) {
        GoFile output = parse(generated, "generated Go server code");
        List<GoFile> siblings = new ArrayList<>();
        for (String sibling : siblingSources) {
            if (!sibling.isBlank()) {
                siblings.add(parse(sibling, "a Go file next to " + targetPath));
            }
        }

        boolean emptyFile = existing.isBlank();
        GoFile target = emptyFile ? null : parse(existing, targetPath);
        String packageName = emptyFile ? packageForEmptyFile(output, siblings, targetPath) : target.packageName();
        Set<MethodKey> occupied = new HashSet<>();
        Set<MethodKey> existingFields = new HashSet<>();
        Set<String> receiverTypes = new HashSet<>();
        Set<String> packageNames = new HashSet<>();
        if (target != null) {
            occupied.addAll(target.methods().keySet());
            existingFields.addAll(target.fields());
            receiverTypes.addAll(target.types());
            packageNames.addAll(target.packageNames());
        }
        for (GoFile sibling : siblings) {
            if (packageName.equals(sibling.packageName())) {
                occupied.addAll(sibling.methods().keySet());
                existingFields.addAll(sibling.fields());
                receiverTypes.addAll(sibling.types());
                packageNames.addAll(sibling.packageNames());
            }
        }

        if (emptyFile && output.types().stream().noneMatch(receiverTypes::contains)) {
            for (String name : output.packageNames()) {
                if (!name.equals("init") && !name.equals("_") && packageNames.contains(name)) {
                    throw new IllegalArgumentException("Go declaration " + name + " already exists in the package for "
                            + targetPath + ".");
                }
            }
            String body = generated.substring(output.bodyStart()).strip();
            List<Import> required = requiredImports(output.imports(), body);
            packageNames.addAll(output.packageNames());
            checkPackageNameConflicts(required, packageNames, targetPath);
            return new CodeMerge(List.of(new CodeMerge.Change(0,
                    "package " + packageName + "\n\n" + renderImports(required) + body + "\n")), List.of());
        }

        List<String> skipped = new ArrayList<>();
        List<String> methods = new ArrayList<>();
        for (var entry : output.methods().entrySet()) {
            MethodKey key = entry.getKey();
            if (key.name().equals("Init")) {
                continue;
            }
            if (occupied.contains(key)) {
                skipped.add(key.toString());
            } else if (existingFields.contains(key)) {
                skipped.add(key + " (field already exists)");
            } else {
                if (!receiverTypes.contains(key.receiver())) {
                    throw new IllegalArgumentException("Go receiver type " + key.receiver() + " was not found in package "
                            + packageName + " for " + targetPath + ".");
                }
                methods.add(entry.getValue());
            }
        }
        if (methods.isEmpty()) {
            return new CodeMerge(List.of(), skipped);
        }

        String body = String.join("\n\n", methods) + "\n";
        List<Import> required = requiredImports(output.imports(), body);
        if (emptyFile) {
            checkPackageNameConflicts(required, packageNames, targetPath);
            String text = "package " + packageName + "\n\n" + renderImports(required) + body;
            return new CodeMerge(List.of(new CodeMerge.Change(0, text)), skipped);
        }

        List<Import> missing = new ArrayList<>();
        Map<String, String> qualifiers = new LinkedHashMap<>();
        for (Import item : required) {
            Import present = target.imports().stream().filter(candidate -> candidate.path().equals(item.path()))
                    .findFirst().orElse(null);
            if (present != null) {
                if (!IDENT.matcher(present.qualifier()).matches() || present.qualifier().equals("_")) {
                    throw new IllegalArgumentException("Go import " + item.path() + " needs a named qualifier in "
                            + targetPath + ".");
                }
                if (!item.qualifier().equals(present.qualifier())) {
                    qualifiers.put(item.qualifier(), present.qualifier());
                }
            } else {
                boolean collision = target.imports().stream()
                        .anyMatch(candidate -> candidate.qualifier().equals(item.qualifier()));
                if (collision) {
                    throw new IllegalArgumentException("Go import name " + item.qualifier()
                            + " already refers to another path in " + targetPath + ".");
                }
                missing.add(item);
            }
        }

        String qualifiedBody = rewriteQualifiers(body, qualifiers, targetPath);
        String tail = breakBefore(existing) + qualifiedBody;
        int importOffset = target.importsEnd();
        if (missing.isEmpty()) {
            return new CodeMerge(List.of(new CodeMerge.Change(existing.length(), tail)), skipped);
        }
        checkPackageNameConflicts(missing, packageNames, targetPath);
        String imports = breakBefore(existing.substring(0, importOffset)) + renderImports(missing);
        if (importOffset == existing.length()) {
            return new CodeMerge(List.of(new CodeMerge.Change(importOffset, imports + qualifiedBody)), skipped);
        }
        return new CodeMerge(List.of(new CodeMerge.Change(importOffset, imports),
                new CodeMerge.Change(existing.length(), tail)), skipped);
    }

    private static String packageForEmptyFile(GoFile output, List<GoFile> siblings, String targetPath) {
        List<String> packages = siblings.stream().map(GoFile::packageName).distinct().toList();
        if (packages.size() <= 1) {
            return packages.isEmpty() ? output.packageName() : packages.get(0);
        }
        if (!packages.contains(output.packageName())) {
            throw new IllegalArgumentException("Choose a Go package in " + targetPath + " before inserting methods.");
        }
        return output.packageName();
    }

    private static String breakBefore(String text) {
        return text.endsWith("\n\n") ? "" : text.endsWith("\n") ? "\n" : "\n\n";
    }

    private static void checkPackageNameConflicts(List<Import> imports, Set<String> packageNames, String targetPath) {
        for (Import item : imports) {
            if (packageNames.contains(item.qualifier())) {
                throw new IllegalArgumentException("Go import name " + item.qualifier()
                        + " conflicts with an existing package declaration for " + targetPath + ".");
            }
        }
    }

    private static String renderImports(List<Import> imports) {
        if (imports.isEmpty()) {
            return "";
        }
        StringBuilder source = new StringBuilder("import (\n");
        for (Import item : imports) {
            source.append('\t').append(item.source()).append('\n');
        }
        return source.append(")\n\n").toString();
    }

    private static List<Import> requiredImports(List<Import> imports, String body) {
        List<Token> tokens = tokens(body);
        Set<String> qualifiers = new HashSet<>();
        for (int index = 0; index + 2 < tokens.size(); index++) {
            if (isQualifier(tokens, index)) {
                qualifiers.add(tokens.get(index).text());
            }
        }
        Map<String, Import> byPath = new LinkedHashMap<>();
        Map<String, String> byQualifier = new LinkedHashMap<>();
        for (Import item : imports) {
            if (qualifiers.contains(item.qualifier())) {
                byPath.putIfAbsent(item.path(), item);
                String prior = byQualifier.putIfAbsent(item.qualifier(), item.path());
                if (prior != null && !prior.equals(item.path())) {
                    throw new IllegalArgumentException("Generated Go import name " + item.qualifier()
                            + " refers to both " + prior + " and " + item.path() + ".");
                }
            }
        }
        return List.copyOf(byPath.values());
    }

    private static String rewriteQualifiers(String source, Map<String, String> qualifiers, String targetPath) {
        if (qualifiers.isEmpty()) {
            return source;
        }
        var tokens = tokens(source);
        for (int index = 0; index < tokens.size(); index++) {
            String name = tokens.get(index).text();
            if (qualifiers.containsValue(name) && !at(tokens, index - 1, ".")
                    && !(index + 2 < tokens.size() && qualifiers.containsKey(name) && isQualifier(tokens, index))) {
                throw new IllegalArgumentException("Go import alias " + name
                        + " conflicts with an identifier in the generated method for " + targetPath + ".");
            }
        }
        StringBuilder updated = new StringBuilder(source);
        for (int index = tokens.size() - 3; index >= 0; index--) {
            Token token = tokens.get(index);
            String alias = qualifiers.get(token.text());
            if (alias != null && isQualifier(tokens, index)) {
                updated.replace(token.start(), token.end(), alias);
            }
        }
        return updated.toString();
    }

    private static boolean isQualifier(List<Token> tokens, int index) {
        return tokens.get(index).isIdentifier() && at(tokens, index + 1, ".")
                && tokens.get(index + 2).isIdentifier() && (index == 0 || !at(tokens, index - 1, "."));
    }

    private static GoFile parse(String source, String description) {
        List<Token> tokens = tokens(source);
        if (!at(tokens, 0, "package") || tokens.size() < 2 || !tokens.get(1).isIdentifier()) {
            throw new IllegalArgumentException("Expected a Go package declaration in " + description + ".");
        }
        int index = 2;
        int importsEnd = endOfLine(source, tokens, index);
        while (at(tokens, index, ";")) {
            index++;
        }
        List<Import> imports = new ArrayList<>();
        while (at(tokens, index, "import")) {
            index++;
            if (at(tokens, index, "(")) {
                int close = matching(tokens, index, description);
                index++;
                while (index < close) {
                    index = at(tokens, index, ";") ? index + 1 : readImport(tokens, index, imports, description);
                }
                index = close + 1;
            } else {
                index = readImport(tokens, index, imports, description);
            }
            importsEnd = endOfLine(source, tokens, index);
            while (at(tokens, index, ";")) {
                index++;
            }
        }

        int bodyStart = index < tokens.size() ? leadingCommentStart(source, tokens.get(index).start()) : source.length();
        Map<MethodKey, String> methods = new LinkedHashMap<>();
        Set<String> types = new HashSet<>();
        Set<String> packageNames = new HashSet<>();
        Set<MethodKey> fields = new HashSet<>();
        while (index < tokens.size()) {
            if (at(tokens, index, "type")) {
                forEachSpec(tokens, index + 1, source, description,
                        spec -> readType(tokens, spec, source, types, fields, description));
            } else if (at(tokens, index, "var") || at(tokens, index, "const")) {
                forEachSpec(tokens, index + 1, source, description,
                        spec -> readDeclaredNames(tokens, spec, packageNames));
            } else if (at(tokens, index, "func") && isIdentifier(tokens, index + 1)
                    && (at(tokens, index + 2, "(") || at(tokens, index + 2, "["))) {
                packageNames.add(tokens.get(index + 1).text());
            }
            if (at(tokens, index, "func") && at(tokens, index + 1, "(")) {
                int receiverEnd = matching(tokens, index + 1, description);
                int nameIndex = receiverEnd + 1;
                String receiver = receiver(tokens, index + 2, receiverEnd);
                if (receiver != null && nameIndex < tokens.size() && tokens.get(nameIndex).isIdentifier()
                        && !at(tokens, nameIndex, "func") && at(tokens, nameIndex + 1, "(")) {
                    int body = findMethodBody(tokens, matching(tokens, nameIndex + 1, description) + 1, description);
                    int end = matching(tokens, body, description);
                    var key = new MethodKey(receiver, tokens.get(nameIndex).text());
                    methods.putIfAbsent(key, source.substring(leadingCommentStart(source, tokens.get(index).start()),
                            tokens.get(end).end()).strip());
                    index = end + 1;
                    continue;
                }
            }
            index = afterGroup(tokens, index, description);
        }
        packageNames.addAll(types);
        return new GoFile(tokens.get(1).text(), imports, types, packageNames, fields, methods, bodyStart, importsEnd);
    }

    private static int readImport(List<Token> tokens, int index, List<Import> imports, String description) {
        String alias = "";
        if (index < tokens.size() && !isString(tokens.get(index).text())) {
            alias = tokens.get(index).text();
            index++;
        }
        if (index >= tokens.size() || !isString(tokens.get(index).text())) {
            throw new IllegalArgumentException("Invalid Go import in " + description + ".");
        }
        String literal = tokens.get(index).text();
        String path = literal.substring(1, literal.length() - 1);
        if (path.contains("\\") || path.contains("\"")) {
            throw new IllegalArgumentException("Use a plain Go import path in " + description + " before inserting code.");
        }
        imports.add(new Import(alias, path));
        return index + 1;
    }

    private static boolean isString(String token) {
        return token.length() >= 2 && (token.startsWith("\"") || token.startsWith("`"));
    }

    private static void forEachSpec(List<Token> tokens, int index, String source, String description, IntConsumer spec) {
        if (isIdentifier(tokens, index)) {
            spec.accept(index);
        } else if (at(tokens, index, "(")) {
            int close = matching(tokens, index, description);
            boolean newSpec = true;
            for (int item = index + 1; item < close; ) {
                if (newSpec && isIdentifier(tokens, item)) {
                    spec.accept(item);
                }
                int next = afterGroup(tokens, item, description);
                newSpec = startsNextSpec(tokens, source, next);
                item = next;
            }
        }
    }

    private static boolean startsNextSpec(List<Token> tokens, String source, int next) {
        String previous = tokens.get(next - 1).text();
        if (previous.equals(";")) {
            return true;
        }
        int newline = source.indexOf('\n', tokens.get(next - 1).end());
        return newline >= 0 && newline < tokens.get(next).start()
                && (tokens.get(next - 1).isIdentifier() || Character.isDigit(previous.charAt(0))
                    || isString(previous) || previous.startsWith("'") || ")]}".contains(previous));
    }

    private static void readDeclaredNames(List<Token> tokens, int index, Set<String> names) {
        while (isIdentifier(tokens, index)) {
            names.add(tokens.get(index).text());
            if (!at(tokens, index + 1, ",")) {
                return;
            }
            index += 2;
        }
    }

    private static void readType(List<Token> tokens, int index, String source, Set<String> types, Set<MethodKey> fields,
                                 String description) {
        String receiver = tokens.get(index).text();
        types.add(receiver);
        int body = index + 1;
        if (at(tokens, body, "[")) {
            int close = matching(tokens, body, description);
            if (close < body + 3 || !tokens.get(body + 1).isIdentifier()) {
                return;
            }
            body = close + 1;
        }
        if (!at(tokens, body, "struct") || !at(tokens, body + 1, "{")) {
            return;
        }

        int close = matching(tokens, body + 1, description);
        boolean newField = true;
        for (int item = body + 2; item < close; ) {
            if (newField) {
                int name = at(tokens, item, "*") ? item + 1 : item;
                if (at(tokens, name + 1, ".")) {
                    name += 2;
                }
                while (name < close && tokens.get(name).isIdentifier()) {
                    fields.add(new MethodKey(receiver, tokens.get(name).text()));
                    if (!at(tokens, name + 1, ",")) {
                        break;
                    }
                    name += 2;
                }
            }
            int next = afterGroup(tokens, item, description);
            newField = startsNextSpec(tokens, source, next);
            item = next;
        }
    }

    private static int findMethodBody(List<Token> tokens, int start, String description) {
        for (int index = start; index < tokens.size(); index = afterGroup(tokens, index, description)) {
            if (at(tokens, index, "{") && !at(tokens, index - 1, "struct") && !at(tokens, index - 1, "interface")) {
                return index;
            }
            if (at(tokens, index, ";")) {
                break;
            }
        }
        throw new IllegalArgumentException("Could not read a Go method body in " + description + ".");
    }

    private static String receiver(List<Token> tokens, int start, int end) {
        String name = null;
        for (int index = start; index < end && !at(tokens, index, "["); index++) {
            if (tokens.get(index).isIdentifier()) {
                name = tokens.get(index).text();
            }
        }
        return name;
    }

    private static int endOfLine(String source, List<Token> tokens, int next) {
        if (at(tokens, next, ";")) {
            next++;
        }
        int end = tokens.get(next - 1).end();
        int limit = next == tokens.size() ? source.length() : tokens.get(next).start();
        int index = end;
        while (index < limit) {
            if (source.charAt(index) == '\n') {
                return index + 1;
            }
            if (source.startsWith("/*", index)) {
                int close = source.indexOf("*/", index + 2);
                index = close == -1 ? limit : close + 2;
            } else if (source.startsWith("//", index)) {
                int newline = source.indexOf('\n', index + 2);
                return newline == -1 ? limit : newline + 1;
            } else {
                index++;
            }
        }
        return next == tokens.size() ? limit : end;
    }

    private static int leadingCommentStart(String source, int start) {
        int lineStart = source.lastIndexOf('\n', start - 1) + 1;
        if (!source.substring(lineStart, start).isBlank()) {
            return start;
        }
        while (lineStart > 0) {
            int previousStart = source.lastIndexOf('\n', lineStart - 2) + 1;
            if (!source.substring(previousStart, lineStart - 1).stripLeading().startsWith("//")) {
                break;
            }
            lineStart = previousStart;
        }
        return lineStart;
    }

    private static int afterGroup(List<Token> tokens, int index, String description) {
        return switch (tokens.get(index).text()) {
            case "(", "[", "{" -> matching(tokens, index, description) + 1;
            default -> index + 1;
        };
    }

    private static int matching(List<Token> tokens, int start, String description) {
        String open = tokens.get(start).text();
        String close = switch (open) {
            case "(" -> ")";
            case "[" -> "]";
            default -> "}";
        };
        int depth = 0;
        for (int index = start; index < tokens.size(); index++) {
            if (at(tokens, index, open)) {
                depth++;
            } else if (at(tokens, index, close) && --depth == 0) {
                return index;
            }
        }
        throw new IllegalArgumentException("Unbalanced Go declaration in " + description + ".");
    }

    private static boolean at(List<Token> tokens, int index, String value) {
        return index >= 0 && index < tokens.size() && tokens.get(index).text().equals(value);
    }

    private static boolean isIdentifier(List<Token> tokens, int index) {
        return index < tokens.size() && tokens.get(index).isIdentifier();
    }

    private static List<Token> tokens(String source) {
        var matcher = TOKEN.matcher(source);
        List<Token> tokens = new ArrayList<>();
        while (matcher.find()) {
            String token = matcher.group();
            if (!token.isBlank() && !token.startsWith("//") && !token.startsWith("/*") && !token.equals("\uFEFF")) {
                tokens.add(new Token(token, matcher.start(), matcher.end()));
            }
        }
        return tokens;
    }
}
