package com.hbuf.idea.language.generator;

import com.hbuf.idea.language.editor.HbufDataField;
import com.hbuf.idea.language.editor.VelocityUtil;
import com.hbuf.idea.language.psi.HbufAnnotationElement;
import com.hbuf.idea.language.psi.HbufAnnotationFieldElement;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufDataFieldElement;
import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.util.PsiTreeUtil;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.Velocity;
import org.apache.velocity.app.VelocityEngine;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public final class HbufCodeGenerator {
    public record Artifact(String kind, String language, String content, String title) {
    }

    private record Template(String kind, String language, String title, String resource) {
    }

    private static final List<Template> TEMPLATES = List.of(
            new Template("hbuf_server", "hbuf", "Hbuf Server Code", "Server.hbuf.vm"),
            new Template("hbuf_manage", "hbuf", "Hbuf Manage Code", "Manage.hbuf.vm"),
            new Template("hbuf_power", "hbuf", "Hbuf Power Code", "Power.hbuf.vm"),
            new Template("hbuf_id", "hbuf", "Hbuf Id Code", "Id.hbuf.vm"),
            new Template("go_server", "go", "Go Server Code", "Server.go.vm"),
            new Template("go_manage", "go", "Golang Manage Code", "Manage.go.vm"),
            new Template("vue_list", "vue", "Vue ListPage Code", "ListPage.vue.vm"),
            new Template("vue_info", "vue", "Vue InfoPage Code", "InfoPage.vue.vm"),
            new Template("vue_route", "ts", "Vue Router Code", "Router.ts.vm"),
            new Template("vue_lang", "json", "Vue Lang Code", "Lang.json.vm"),
            new Template("sql", "sql", "Create Table SQL Code", "Sql.sql.vm")
    );
    private static final List<String> TARGET_NAMES = TEMPLATES.stream().map(Template::kind).toList();
    private static final Map<String, String> OPERATIONS = Map.of(
            "list", "genList",
            "export", "genExport",
            "add", "genAdd",
            "get", "genGet",
            "set", "genSet",
            "del", "genDel",
            "status", "genStatus"
    );

    private static final VelocityEngine ENGINE;

    static {
        Properties properties = new Properties();
        properties.setProperty("resource.loader", "class");
        properties.setProperty("class.resource.loader.class", "org.apache.velocity.runtime.resource.loader.ClasspathResourceLoader");
        ENGINE = new VelocityEngine(properties);
        ENGINE.setProperty(Velocity.INPUT_ENCODING, "UTF-8");
        ENGINE.setProperty("file.resource.loader.unicode", "true");
        ENGINE.init();
    }

    private HbufCodeGenerator() {
    }

    public static Map<String, String> targetTitles() {
        Map<String, String> titles = new LinkedHashMap<>();
        for (Template template : TEMPLATES) {
            titles.put(template.kind(), template.title());
        }
        return Collections.unmodifiableMap(titles);
    }

    /**
     * Generates source from the named declaration in template order. Null targets or operations
     * select all known options, and empty lists select none. The caller must hold PSI read access.
     */
    public static @NotNull List<Artifact> generate(
            @NotNull HbufFile file, @NotNull String dataName,
            @Nullable List<String> targets, @Nullable List<String> operations) {
        Set<String> selectedTargets = resolveOptions(targets, TARGET_NAMES, "target");
        Set<String> selectedOperations = resolveOptions(operations, OPERATIONS.keySet(), "operation");
        HbufDataElement declaration = PsiTreeUtil.findChildrenOfAnyType(file, HbufDataElement.class).stream()
                .filter(element -> dataName.equals(element.getName()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Data declaration '" + dataName + "' was not found in " + file.getName()));

        VelocityContext context = new VelocityContext();
        context.put("util", new VelocityUtil());
        HbufUtil.getPackageNames(file).forEach((language, name) -> context.put(language + "Package", name));
        var sqlTypes = selectedTargets.contains("sql") ? HbufSqlEnums.visibleTypes(file) : Map.<String, PsiNamedElement>of();
        addDataInfo(context, declaration, sqlTypes);
        context.put("dataName", dataName);
        OPERATIONS.forEach((operation, flag) -> context.put(flag, selectedOperations.contains(operation)));

        List<Artifact> artifacts = new ArrayList<>();
        for (Template template : TEMPLATES) {
            if (selectedTargets.contains(template.kind())) {
                String content = render(new VelocityContext(context), template.resource());
                artifacts.add(new Artifact(template.kind(), template.language(), content, template.title()));
            }
        }
        return List.copyOf(artifacts);
    }

    private static Set<String> resolveOptions(
            @Nullable List<String> selected, Collection<String> available, String label) {
        if (selected == null) {
            return Set.copyOf(available);
        }
        for (String option : selected) {
            if (option == null || !available.contains(option)) {
                throw new IllegalArgumentException("Unknown " + label + " '" + option + "'. Expected one of " + available);
            }
        }
        return Set.copyOf(selected);
    }

    private static void addDataInfo(VelocityContext context, HbufDataElement declaration, Map<String, PsiNamedElement> sqlTypes) {
        PsiElement comment = declaration.getComment();
        String tableComment = comment == null ? "" : commentText(comment);
        if (comment != null) {
            context.put("comment", tableComment);
        }
        context.put("sqlTableComment", tableComment);
        Map<HbufEnumElement, String> enumComments = new LinkedHashMap<>();
        List<HbufDataField> fields = new ArrayList<>();
        for (HbufDataFieldElement element : declaration.getFields()) {
            boolean hasDbIndex = hasDatabaseKey(element);
            if (hasDbIndex) {
                context.put("dbIndex", element.getName());
            }

            HbufDataField field = new HbufDataField();
            field.setName(hasDbIndex ? "id" : element.getName());
            var type = element.getTypeStatement();
            field.setType(type.getText());
            comment = element.getComment();
            String fieldComment = comment == null ? "" : commentText(comment);
            var base = type.getTypeBase();
            if (base != null && base.getIdentName() != null && sqlTypes.get(base.getName()) instanceof HbufEnumElement enumeration) {
                field.setSqlType("INT");
                field.setDefaultValue("NOT NULL DEFAULT 0");
                String values = enumComments.computeIfAbsent(enumeration, HbufSqlEnums::describe);
                if (!values.isEmpty()) {
                    fieldComment = fieldComment.isEmpty() ? values : fieldComment + "; " + values;
                }
            } else {
                field.setSqlType(getSqlType(field.getType()));
                field.setDefaultValue(getDefaultValue(field.getType()));
            }
            field.setComment(fieldComment);
            fields.add(field);
        }
        context.put("fields", fields);
    }

    private static String commentText(PsiElement comment) {
        return comment.getText().replaceFirst("//", "").trim();
    }

    private static boolean hasDatabaseKey(HbufDataFieldElement element) {
        for (HbufAnnotationElement annotation : PsiTreeUtil.findChildrenOfAnyType(element, HbufAnnotationElement.class)) {
            if ("db".equals(annotation.getName())) {
                for (HbufAnnotationFieldElement field : annotation.getFields()) {
                    if ("key".equals(field.getIdentName().getName()) && field.getValues().contains("\"true\"")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static String getDefaultValue(String type) {
        return switch (type.replace("?", "")) {
            case "int8", "int16", "int32", "uint8", "uint16", "int64", "uint32", "uint64", "float", "double",
                 "decimal" -> "NOT NULL DEFAULT 0";
            case "bool" -> "NOT NULL DEFAULT false";
            default -> "NULL";
        };
    }

    private static String getSqlType(String type) {
        return switch (type.replace("?", "")) {
            case "int8" -> "INT8";
            case "int16", "int32", "uint8", "uint16" -> "INT";
            case "int64", "uint32", "uint64" -> "BIGINT";
            case "bool" -> "BOOLEAN";
            case "float" -> "FLOAT";
            case "double" -> "DOUBLE";
            case "bytes" -> "BLOB";
            case "string" -> "VARCHAR(200)";
            case "date" -> "TIMESTAMP(3)";
            case "decimal" -> "DECIMAL(22,6)";
            default -> "TEXT";
        };
    }

    private static String render(VelocityContext context, String templateName) {
        InputStream stream = HbufCodeGenerator.class.getResourceAsStream("/templates/" + templateName);
        if (stream == null) {
            throw new IllegalStateException("Missing code generation template " + templateName);
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            StringWriter writer = new StringWriter();
            ENGINE.evaluate(context, writer, templateName, reader);
            return StringUtil.convertLineSeparators(writer.toString());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read code generation template " + templateName, e);
        }
    }
}
