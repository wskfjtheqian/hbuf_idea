package com.hbuf.idea.language.editor;

import com.intellij.openapi.util.text.StringUtil;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class VueRouterMerger {
    private static final Set<String> ROUTE_ARRAY_NAMES = Set.of("routes", "router", "navMenus");
    private static final Set<String> DECLARATIONS = Set.of("const", "let", "var");
    private static final Set<String> REGEX_PREFIXES = Set.of("(", "[", "{", "=", ":", ",", ";", "!", "?", "=>", "return");
    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}$_][\\p{L}\\p{N}$_]*");
    private static final Pattern TOKENS = Pattern.compile("[\\s\\uFEFF]+|//[^\\r\\n]*|/\\*.*?\\*/|"
            + "'(?:\\\\.|[^'\\\\\\r\\n])*+'|\"(?:\\\\.|[^\"\\\\\\r\\n])*+\"|`(?:\\\\.|[^`\\\\])*+`|"
            + IDENTIFIER.pattern() + "|=>|.", Pattern.DOTALL);

    private enum ArrayKind { ROUTES, NAVIGATION, ROUTER_ROOT }

    private record Token(String text, int start, int end) {
    }

    private record Segment(int first, int end) {
    }

    private record RouteArray(int opening, int closing, List<Route> routes, int itemCount) {
    }

    private record Route(int opening, int closing, @Nullable String name, @Nullable String path, int pathOffset,
                         @Nullable RouteArray children) {
        String label() {
            return name != null ? name : path != null ? path : "unnamed route";
        }
    }

    private record RootArray(RouteArray array, ArrayKind kind) {
    }

    private record Append(RouteArray array, List<String> items, Set<String> paths) {
    }

    private VueRouterMerger() {
    }

    static CodeMerge merge(String existing, String generated, @Nullable String packageName, String targetPath) {
        var target = new Source(existing, targetPath);
        var output = new Source(generated, "generated Vue Router code");
        RootArray root = target.rootArray();
        RouteArray incoming = output.rootArray().array();
        if (incoming.routes().size() != incoming.itemCount()) {
            throw new IllegalArgumentException("Expected literal objects in the generated Vue route array.");
        }
        var merge = new RouteMerge(target, output, root);
        RouteArray destination = root.array();
        if (root.kind() == ArrayKind.NAVIGATION) {
            RouteArray packageRoutes = packageName == null || packageName.isBlank()
                    ? null : merge.childrenOf("nav." + packageName + "Manage");
            RouteArray rootRoutes = merge.childrenOf("nav.root");
            destination = packageRoutes != null ? packageRoutes : rootRoutes != null ? rootRoutes : destination;
        }
        merge.appendMissing(destination, incoming.routes());
        return merge.result();
    }

    private static final class RouteMerge {
        private final Source target;
        private final Source output;
        private final int rootOpening;
        private final boolean absoluteRootPaths;
        private final Map<String, List<Route>> routesByName = new LinkedHashMap<>();
        private final Set<String> names = new HashSet<>();
        private final Set<String> skipped = new LinkedHashSet<>();
        private final Map<Integer, Append> additions = new LinkedHashMap<>();

        RouteMerge(Source target, Source output, RootArray root) {
            this.target = target;
            this.output = output;
            rootOpening = root.array().opening();
            List<String> paths = root.array().routes().stream().map(Route::path).filter(path -> path != null).toList();
            absoluteRootPaths = root.kind() == ArrayKind.ROUTER_ROOT || root.kind() == ArrayKind.ROUTES
                    && !paths.isEmpty() && paths.stream().allMatch(path -> path.startsWith("/"));
            collectRoutes(root.array());
            names.addAll(routesByName.keySet());
        }

        private void collectRoutes(RouteArray array) {
            for (Route route : array.routes()) {
                if (route.name() != null) {
                    routesByName.computeIfAbsent(route.name(), name -> new ArrayList<>()).add(route);
                }
                if (route.children() != null) {
                    collectRoutes(route.children());
                }
            }
        }

        private @Nullable RouteArray childrenOf(String name) {
            var matches = routesByName.getOrDefault(name, List.of());
            return matches.size() == 1 ? matches.get(0).children() : null;
        }

        private void appendMissing(RouteArray destination, List<Route> incoming) {
            boolean absolutePaths = absoluteRootPaths && destination.opening() == rootOpening;
            Append append = additions.computeIfAbsent(destination.opening(), key -> {
                Set<String> paths = new HashSet<>();
                for (Route route : destination.routes()) {
                    if (route.path() != null) {
                        paths.add(normalizePath(route.path(), absolutePaths));
                    }
                }
                return new Append(destination, new ArrayList<>(), paths);
            });
            for (Route route : incoming) {
                if (route.name() != null && names.contains(route.name())) {
                    skipped.add(route.label());
                    RouteArray children = childrenOf(route.name());
                    if (children != null && route.children() != null) {
                        appendMissing(children, route.children().routes());
                    }
                } else {
                    String literal = newRoute(route, append.paths(), absolutePaths);
                    if (literal != null) {
                        append.items().add(literal);
                    }
                }
            }
        }

        private @Nullable String newRoute(Route route, Set<String> siblingPaths, boolean absolutePaths) {
            if (route.name() != null && names.contains(route.name())
                    || route.path() != null && !siblingPaths.add(normalizePath(route.path(), absolutePaths))) {
                skipped.add(route.label());
                return null;
            }
            if (route.name() != null) {
                names.add(route.name());
            }
            int start = output.tokens.get(route.opening()).start();
            int end = output.tokens.get(route.closing()).end();
            int prefixOffset = absolutePaths && route.path() != null && !route.path().startsWith("/")
                    ? route.pathOffset() - start + 1 : -1;
            String literal = output.text.substring(start, end);
            RouteArray children = route.children();
            if (children != null && !children.routes().isEmpty()) {
                if (children.routes().size() != children.itemCount()) {
                    throw new IllegalArgumentException("Expected literal child routes in the generated Vue Router code.");
                }
                Set<String> childPaths = new HashSet<>();
                List<String> renderedChildren = new ArrayList<>();
                for (Route child : children.routes()) {
                    String rendered = newRoute(child, childPaths, false);
                    if (rendered != null) {
                        renderedChildren.add(rendered);
                    }
                }
                if (renderedChildren.size() != children.routes().size()
                        || renderedChildren.stream().anyMatch(routeText -> routeText.contains("\n"))) {
                    int from = output.tokens.get(children.opening()).end();
                    int to = output.tokens.get(children.closing()).start();
                    String indent = output.indentAt(to);
                    String body = renderedChildren.isEmpty() ? "" : "\n" + formatItems(renderedChildren, indent + "    ") + indent;
                    literal = new StringBuilder(literal).replace(from - start, to - start, body).toString();
                    if (prefixOffset >= to - start) {
                        prefixOffset += body.length() - (to - from);
                    }
                }
            }
            if (prefixOffset >= 0) {
                literal = new StringBuilder(literal).insert(prefixOffset, '/').toString();
            }
            return withoutIndent(literal, output.indentAt(start));
        }

        private CodeMerge result() {
            var changes = new ArrayList<CodeMerge.Change>();
            for (Append append : additions.values()) {
                if (!append.items().isEmpty()) {
                    changes.addAll(target.append(append.array(), append.items()));
                }
            }
            return new CodeMerge(changes, List.copyOf(skipped));
        }
    }

    private static final class Source {
        private final String text;
        private final String description;
        private final List<Token> tokens;
        private final int[] pairs;

        Source(String text, String description) {
            this.text = text;
            this.description = description;
            tokens = tokenize(text);
            pairs = buildPairs();
        }

        private int[] buildPairs() {
            var openings = new ArrayDeque<Integer>();
            int[] result = new int[tokens.size()];
            for (int i = 0; i < tokens.size(); i++) {
                switch (tokens.get(i).text()) {
                    case "{", "[", "(" -> openings.push(i);
                    case "}", "]", ")" -> {
                        String expected = switch (tokens.get(i).text()) {
                            case "}" -> "{";
                            case "]" -> "[";
                            default -> "(";
                        };
                        if (openings.isEmpty() || !at(openings.peek(), expected)) {
                            throw unbalanced();
                        }
                        result[openings.pop()] = i;
                    }
                }
            }
            if (!openings.isEmpty()) {
                throw unbalanced();
            }
            return result;
        }

        private IllegalArgumentException unbalanced() {
            return new IllegalArgumentException("Unbalanced TypeScript delimiters in " + description + ".");
        }

        private RootArray rootArray() {
            var candidates = new LinkedHashMap<Integer, ArrayKind>();
            var arraysByName = new LinkedHashMap<String, Integer>();
            var routerBindings = new LinkedHashSet<String>();
            var routerArrays = new LinkedHashSet<Integer>();
            for (int index = 0; index < tokens.size(); index = after(index)) {
                String token = tokens.get(index).text();
                if (DECLARATIONS.contains(token) && index + 1 < tokens.size()) {
                    String name = tokens.get(index + 1).text();
                    int initializer = arrayInitializer(index + 2);
                    if (initializer >= 0 && IDENTIFIER.matcher(name).matches()) {
                        arraysByName.put(name, initializer);
                        if (ROUTE_ARRAY_NAMES.contains(name)) {
                            candidates.put(initializer, name.equals("navMenus") ? ArrayKind.NAVIGATION : ArrayKind.ROUTES);
                        }
                    }
                } else if (at(index, "createRouter") && at(index + 1, "(") && at(index + 2, "{")) {
                    Segment routes = fields(index + 2).get("routes");
                    if (routes != null && isLiteral(routes, "[")) {
                        candidates.put(routes.first(), ArrayKind.ROUTER_ROOT);
                        routerArrays.add(routes.first());
                    } else if (routes != null && routes.end() == routes.first() + 1) {
                        routerBindings.add(tokens.get(routes.first()).text());
                    } else if (routes == null && segments(index + 2).stream()
                            .anyMatch(property -> property.end() == property.first() + 1 && at(property.first(), "routes"))) {
                        routerBindings.add("routes");
                    }
                } else if (at(index, "export") && at(index + 1, "default") && at(index + 2, "[")) {
                    candidates.put(index + 2, ArrayKind.ROUTES);
                }
            }
            for (String name : routerBindings) {
                Integer initializer = arraysByName.get(name);
                if (initializer != null) {
                    candidates.put(initializer, name.equals("navMenus") ? ArrayKind.NAVIGATION : ArrayKind.ROUTER_ROOT);
                    routerArrays.add(initializer);
                }
            }
            if (!routerArrays.isEmpty() || !routerBindings.isEmpty()) {
                candidates.keySet().retainAll(routerArrays);
            }
            if (candidates.isEmpty() && at(0, "[")) {
                candidates.put(0, ArrayKind.ROUTES);
            }
            if (candidates.size() != 1) {
                throw new IllegalArgumentException("Expected one literal Vue route array in " + description + ".");
            }
            var candidate = candidates.entrySet().iterator().next();
            return new RootArray(routeArray(candidate.getKey()), candidate.getValue());
        }

        private int arrayInitializer(int start) {
            if (!at(start, ":") && !at(start, "=")) {
                return -1;
            }
            for (int index = start; index < tokens.size(); index = after(index)) {
                String token = tokens.get(index).text();
                if (token.equals("=")) {
                    return at(index + 1, "[") ? index + 1 : -1;
                }
                if (token.equals(";") || DECLARATIONS.contains(token) || token.equals("export")) {
                    break;
                }
            }
            return -1;
        }

        private RouteArray routeArray(int opening) {
            List<Segment> items = segments(opening);
            List<Route> routes = new ArrayList<>();
            for (Segment item : items) {
                int start = item.first();
                if (isLiteral(item, "{")) {
                    var fields = fields(start);
                    Segment children = fields.get("children");
                    RouteArray childArray = children != null && isLiteral(children, "[") ? routeArray(children.first()) : null;
                    Segment pathField = fields.get("path");
                    String path = literal(pathField);
                    int pathOffset = pathField == null ? -1 : tokens.get(pathField.first()).start();
                    routes.add(new Route(start, pairs[start], literal(fields.get("name")), path, pathOffset, childArray));
                }
            }
            return new RouteArray(opening, pairs[opening], routes, items.size());
        }

        private boolean isLiteral(Segment segment, String delimiter) {
            int opening = segment.first();
            return at(opening, delimiter) && (segment.end() == pairs[opening] + 1
                    || at(pairs[opening] + 1, "as") || at(pairs[opening] + 1, "satisfies"));
        }

        private Map<String, Segment> fields(int opening) {
            var fields = new LinkedHashMap<String, Segment>();
            for (Segment property : segments(opening)) {
                if (property.first() + 2 < property.end() && at(property.first() + 1, ":")) {
                    Token key = tokens.get(property.first());
                    String name = IDENTIFIER.matcher(key.text()).matches() ? key.text() : stringLiteral(key.text());
                    if (name != null) {
                        fields.put(name, new Segment(property.first() + 2, property.end()));
                    }
                }
            }
            return fields;
        }

        private List<Segment> segments(int opening) {
            List<Segment> items = new ArrayList<>();
            int start = opening + 1;
            int end = pairs[opening];
            for (int index = start; index < end; index = after(index)) {
                if (at(index, ",")) {
                    if (start < index) {
                        items.add(new Segment(start, index));
                    }
                    start = index + 1;
                }
            }
            if (start < end) {
                items.add(new Segment(start, end));
            }
            return items;
        }

        private @Nullable String literal(@Nullable Segment segment) {
            if (segment == null || segment.end() != segment.first() + 1
                    && !at(segment.first() + 1, "as")) {
                return null;
            }
            return stringLiteral(tokens.get(segment.first()).text());
        }

        private boolean at(int index, String expected) {
            return index < tokens.size() && tokens.get(index).text().equals(expected);
        }

        private int after(int index) {
            return Math.max(index, pairs[index]) + 1;
        }

        private List<CodeMerge.Change> append(RouteArray array, List<String> items) {
            Token close = tokens.get(array.closing());
            String closingIndent = indentAt(close.start());
            int lineStart = text.lastIndexOf('\n', close.start() - 1) + 1;
            boolean onOwnLine = text.substring(lineStart, close.start()).isBlank();
            String indent = closingIndent + "    ";
            if (!array.routes().isEmpty()) {
                int firstRoute = tokens.get(array.routes().get(0).opening()).start();
                String itemIndent = indentAt(firstRoute);
                if (firstRoute == text.lastIndexOf('\n', firstRoute - 1) + 1 + itemIndent.length()) {
                    indent = itemIndent.length() > closingIndent.length() ? itemIndent : indent;
                }
            }
            int offset = onOwnLine ? lineStart : close.start();
            String text = (onOwnLine ? "" : "\n") + formatItems(items, indent) + (onOwnLine ? "" : closingIndent);
            if (array.itemCount() > 0 && !at(array.closing() - 1, ",")) {
                int commaOffset = tokens.get(array.closing() - 1).end();
                return List.of(new CodeMerge.Change(commaOffset, ","), new CodeMerge.Change(offset, text));
            }
            return List.of(new CodeMerge.Change(offset, text));
        }

        private String indentAt(int offset) {
            int start = text.lastIndexOf('\n', offset - 1) + 1;
            int end = start;
            while (end < offset && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
                end++;
            }
            return text.substring(start, end);
        }
    }

    private static List<Token> tokenize(String text) {
        var matcher = TOKENS.matcher(text);
        List<Token> tokens = new ArrayList<>();
        while (matcher.find()) {
            String token = matcher.group();
            if (token.isBlank() || token.equals("\uFEFF") || token.startsWith("//") || token.startsWith("/*")) {
                continue;
            }
            int start = matcher.start();
            int end = matcher.end();
            if (token.equals("/") && (tokens.isEmpty() || REGEX_PREFIXES.contains(tokens.get(tokens.size() - 1).text()))) {
                int regexEnd = regexEnd(text, start + 1);
                if (regexEnd > end) {
                    end = regexEnd;
                    token = text.substring(start, end);
                    matcher.region(end, text.length());
                }
            }
            tokens.add(new Token(token, start, end));
        }
        return tokens;
    }

    private static int regexEnd(String text, int start) {
        boolean inClass = false;
        for (int index = start; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c == '\n' || c == '\r') {
                break;
            }
            if (c == '\\') {
                index++;
            } else if (c == '[') {
                inClass = true;
            } else if (c == ']') {
                inClass = false;
            } else if (c == '/' && !inClass) {
                int end = index + 1;
                while (end < text.length() && Character.isAlphabetic(text.charAt(end))) {
                    end++;
                }
                return end;
            }
        }
        return start;
    }

    private static @Nullable String stringLiteral(String token) {
        if (token.length() < 2) {
            return null;
        }
        char quote = token.charAt(0);
        if (quote == '\'' || quote == '"' || quote == '`' && !token.contains("${")) {
            return StringUtil.unescapeStringCharacters(token.substring(1, token.length() - 1));
        }
        return null;
    }

    private static String normalizePath(String path, boolean absolute) {
        int end = path.length();
        while (end > 1 && path.charAt(end - 1) == '/') {
            end--;
        }
        String normalized = path.substring(0, end);
        return absolute && !normalized.startsWith("/") ? "/" + normalized : normalized;
    }

    private static String withoutIndent(String text, String indent) {
        String[] lines = text.split("\n", -1);
        for (int index = 1; index < lines.length; index++) {
            if (lines[index].startsWith(indent)) {
                lines[index] = lines[index].substring(indent.length());
            }
        }
        return String.join("\n", lines);
    }

    private static String formatItems(List<String> items, String indent) {
        var result = new StringBuilder();
        for (String item : items) {
            result.append(indent).append(item.replace("\n", "\n" + indent)).append(",\n");
        }
        return result.toString();
    }
}
