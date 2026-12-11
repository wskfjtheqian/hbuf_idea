package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.util.io.FileUtilRt;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HbufInsertionPaths {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{(?:([^}]*)\\})?");
    private static final Pattern VARIABLE = Pattern.compile("(file|fileName|dataName)|(\\p{L}[a-zA-Z_0-9]*)Package(Path)?");

    private final String fileName;
    private final String dataName;
    private final Map<String, String> packages;

    HbufInsertionPaths(HbufFile source, String dataName) {
        fileName = source.getName();
        this.dataName = dataName;
        packages = ReadAction.computeBlocking(() -> HbufUtil.getPackageNames(source));
    }

    static boolean validate(String pattern) {
        if (!pattern.contains("${")) {
            return false;
        }
        substitute(pattern, Matcher::group);
        return true;
    }

    @Nullable String packageName(String language) {
        return packages.get(language);
    }

    String resolve(String pattern) {
        return substitute(pattern, variable -> {
            String name = variable.group(1);
            if (name != null) {
                return switch (name) {
                    case "dataName" -> dataName;
                    case "fileName" -> fileName;
                    default -> FileUtilRt.getNameWithoutExtension(fileName);
                };
            }
            String language = variable.group(2);
            String packageName = packageName(language);
            if (packageName == null || packageName.isBlank()) {
                throw new IllegalArgumentException(fileName + " needs a package " + language + " declaration to resolve ${"
                        + variable.group() + "}.");
            }
            return variable.group(3) == null ? packageName : packageName.replace('.', '/');
        });
    }

    private static String substitute(String pattern, Function<Matcher, String> replacement) {
        return PLACEHOLDER.matcher(pattern).replaceAll(match -> {
            String token = match.group(1);
            if (token == null) {
                throw new IllegalArgumentException("Close the target path variable with }.");
            }
            Matcher variable = VARIABLE.matcher(token);
            if (!variable.matches()) {
                throw new IllegalArgumentException("Unknown target path variable ${" + token + "}.");
            }
            return Matcher.quoteReplacement(replacement.apply(variable));
        });
    }
}
