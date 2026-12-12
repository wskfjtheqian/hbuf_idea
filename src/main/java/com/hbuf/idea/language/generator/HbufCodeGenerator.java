package com.hbuf.idea.language.generator;

import com.hbuf.idea.language.editor.HbufDataField;
import com.hbuf.idea.language.editor.HbufInsertionSettings;
import com.hbuf.idea.language.editor.VelocityUtil;
import com.hbuf.idea.language.psi.HbufAnnotationElement;
import com.hbuf.idea.language.psi.HbufAnnotationGroupElement;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufDataFieldElement;
import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufUtil;
import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.util.PsiTreeUtil;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.Velocity;
import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.exception.VelocityException;
import org.apache.velocity.runtime.resource.loader.StringResourceLoader;
import org.apache.velocity.util.introspection.SecureUberspector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

public final class HbufCodeGenerator {
    public record Artifact(String kind, String language, String content, String title) {
    }

    private record Template(String kind, String language, String title, String resource) {
    }

    private record DatabaseField(HbufDataFieldElement element, String column, boolean key) {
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
    private static final Set<String> GO_PACKAGE_TARGETS = Set.of(
            "hbuf_server", "hbuf_manage", "go_server", "go_manage", "vue_list", "vue_info", "vue_route");
    private static final Set<String> ROW_OPERATION_TARGETS = Set.of("hbuf_server", "go_server", "vue_list", "vue_info");
    private static final Set<String> ROW_OPERATIONS = Set.of("get", "set", "del", "status");
    private static final Set<String> KEY_TYPES = Set.of("string", "int8", "int16", "int32", "int64",
            "uint8", "uint16", "uint32", "uint64");
    // A matched qualifier belongs to the schema, even when the table name is already normalized.
    private static final Pattern SQL_TABLE_PREFIX = Pattern.compile(
            "(?<schema>(?:(?:[\\p{L}\\p{N}_$]+|`(?:[^`]|``)*`|\"(?:[^\"]|\"\")*\")\\s*\\.\\s*)?+)"
                    + "(?<quote>[`\"]?)_+");

    private static final VelocityEngine ENGINE;
    private static final VelocityEngine PROJECT_TEMPLATE_ENGINE;

    static {
        Properties properties = new Properties();
        properties.setProperty("resource.loader", "class");
        properties.setProperty("class.resource.loader.class", "org.apache.velocity.runtime.resource.loader.ClasspathResourceLoader");
        ENGINE = new VelocityEngine(properties);
        ENGINE.setProperty(Velocity.INPUT_ENCODING, "UTF-8");
        ENGINE.setProperty("file.resource.loader.unicode", "true");
        ENGINE.init();

        PROJECT_TEMPLATE_ENGINE = new VelocityEngine();
        PROJECT_TEMPLATE_ENGINE.setProperty("resource.loaders", "string");
        PROJECT_TEMPLATE_ENGINE.setProperty("resource.loader.string.class", StringResourceLoader.class.getName());
        PROJECT_TEMPLATE_ENGINE.setProperty("resource.loader.string.repository.static", false);
        PROJECT_TEMPLATE_ENGINE.setProperty("introspector.uberspect.class", SecureUberspector.class.getName());
        PROJECT_TEMPLATE_ENGINE.setProperty("velocimacro.inline.local_scope", true);
        PROJECT_TEMPLATE_ENGINE.init();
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

    public static String defaultTemplate(String kind) {
        return readTemplate(templateFor(kind).resource());
    }

    public static String targetLanguage(String kind) {
        return templateFor(kind).language();
    }

    private static Template templateFor(String kind) {
        return TEMPLATES.stream().filter(template -> template.kind().equals(kind)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown generation target '" + kind + "'."));
    }

    /**
     * Generates source from the named declaration in template order. Null targets or operations
     * select all known options, and empty lists select none. Targets that do not apply to the
     * selected operations are omitted. The caller must hold PSI read access.
     */
    public static @NotNull List<Artifact> generate(
            @NotNull HbufFile file, @NotNull String dataName,
            @Nullable List<String> targets, @Nullable List<String> operations) {
        return generate(file, dataName, targets, operations, HbufInsertionSettings.getInstance(file.getProject()).getTemplates());
    }

    public static @NotNull List<Artifact> generate(
            @NotNull HbufFile file, @NotNull String dataName, @Nullable List<String> targets,
            @Nullable List<String> operations, @NotNull Map<String, String> projectTemplates) {
        Set<String> requestedTargets = resolveOptions(targets, TARGET_NAMES, "target");
        Set<String> selectedOperations = resolveOptions(operations, OPERATIONS.keySet(), "operation");
        HbufDataElement declaration = PsiTreeUtil.findChildrenOfAnyType(file, HbufDataElement.class).stream()
                .filter(element -> dataName.equals(element.getName()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Data declaration '" + dataName + "' was not found in " + file.getName()));

        Set<String> applicableTargets = requestedTargets.stream()
                .filter(kind -> appliesToOperations(kind, selectedOperations)).collect(Collectors.toSet());
        Set<String> builtInTargets = applicableTargets.stream()
                .filter(kind -> projectTemplates.get(kind) == null).collect(Collectors.toSet());
        boolean sql = applicableTargets.contains("sql");
        boolean usesDatabaseKey = usesDatabaseKey(builtInTargets, selectedOperations);
        var dataFields = declaration.getFields();
        var fields = databaseFields(dataFields);
        var keys = fields.stream().filter(DatabaseField::key).toList();
        if (keys.size() > 1 && (sql || usesDatabaseKey || builtInTargets.contains("hbuf_id"))) {
            throw new IllegalArgumentException(dataName + " declares multiple database keys. Generated CRUD and SQL need a single key.");
        }
        var key = keys.size() == 1 ? keys.getFirst() : null;
        var keyType = key == null ? null : key.element().getTypeStatement().getTypeBase();
        boolean namedKeyType = keyType != null && keyType.getIdentName() != null;
        Map<String, PsiNamedElement> visibleTypes = sql || namedKeyType ? HbufSqlEnums.visibleTypes(file) : Map.of();
        boolean enumKey = namedKeyType && visibleTypes.get(keyType.getName()) instanceof HbufEnumElement;
        if (key != null && (usesDatabaseKey || sql) && (keyType == null || (!enumKey && !KEY_TYPES.contains(keyType.getName())))) {
            throw new IllegalArgumentException("Database key '" + key.element().getName() + "' in " + dataName
                    + " must use a scalar string, integer, or visible enum type for the selected targets and operations.");
        }
        boolean numericId = keyType != null && "int64".equals(keyType.getName()) && selectedOperations.contains("add");
        Set<String> builtInOperations = selectedOperations;
        if (key == null && builtInTargets.stream().anyMatch(ROW_OPERATION_TARGETS::contains)) {
            // Keep the generated routes, permissions and APIs aligned with the row operations the built-in templates can implement.
            builtInOperations = selectedOperations.stream()
                    .filter(operation -> !ROW_OPERATIONS.contains(operation)).collect(Collectors.toSet());
        }
        String goPackage = HbufUtil.getPackageNames(file).get("go");
        if (goPackage != null) {
            goPackage = StringUtil.unquoteString(goPackage);
        }

        VelocityContext context = new VelocityContext();
        var util = new VelocityUtil();
        context.put("util", util);
        context.put("goPackage", goPackage);
        context.put("dataName", dataName);
        context.put("genNumericId", numericId);
        context.put("hasDbKey", key != null);
        context.put("dbKeyEnum", enumKey);
        var booleanStatus = dataFields.stream()
                .filter(field -> "enabled".equals(field.getName()) || "status".equals(field.getName()))
                .filter(field -> "bool".equals(field.getTypeStatement().getText().replace("?", "")))
                .findFirst().orElse(null);
        context.put("booleanStatus", booleanStatus != null);
        context.put("statusField", booleanStatus == null ? "status" : booleanStatus.getName());
        context.put("dataHasName", dataFields.stream().anyMatch(field -> "name".equals(field.getName())));
        context.put("addCreateTime", selectedOperations.contains("add") && dataFields.stream()
                .anyMatch(field -> "create_time".equals(field.getName()) && field.getTypeStatement().getText().replace("?", "").equals("date")));
        PsiElement dataComment = declaration.getComment();
        String comment = dataComment == null ? "" : commentText(dataComment);
        context.put("comment", comment);
        context.put("sqlTableComment", comment);
        if (key != null && keyType != null) {
            String name = key.element().getName();
            context.put("dbIndex", name);
            context.put("dbKeyColumn", key.column());
            context.put("dbKeyType", keyType.getName());
            context.put("dbKeyGoAddress", keyType.isNullable() ? "&" : "");
            context.put("dbKeyGoName", util.underlineToCamel(name));
            context.put("dbKeyTsName", util.lowerFirst(util.underlineToCamel(name)));
            context.put("dbKeyRouteConversion", switch (keyType.getName()) {
                case "string" -> "String";
                case "int64", "uint64" -> "BigInt";
                default -> "Number";
            });
        }
        if (sql) {
            context.put("sqlTable", sqlTableName(declaration));
            context.put("fields", sqlFields(fields, visibleTypes));
        }

        List<Artifact> artifacts = new ArrayList<>();
        for (Template template : TEMPLATES) {
            String kind = template.kind();
            String custom = projectTemplates.get(kind);
            Set<String> templateOperations = custom == null ? builtInOperations : selectedOperations;
            if (!requestedTargets.contains(kind) || !appliesToOperations(kind, templateOperations)
                    || (custom == null && "hbuf_id".equals(kind) && !numericId)) {
                continue;
            }
            if (GO_PACKAGE_TARGETS.contains(kind) && (goPackage == null || !goPackage.matches("[A-Za-z_][A-Za-z0-9_]*"))) {
                throw new IllegalArgumentException("Go, Hbuf service and Vue page/route targets need a simple package go "
                        + "declaration in " + file.getName() + ", for example package go = \"monitor\".");
            }
            if (custom != null && !TrustedProjects.isTrusted(file.getProject())) {
                throw new IllegalArgumentException("Trust this project in IDEA to use its custom generation templates.");
            }
            var templateContext = new VelocityContext(context);
            OPERATIONS.forEach((operation, flag) -> templateContext.put(flag, templateOperations.contains(operation)));
            templateContext.put("genListQuery", templateOperations.contains("list") || templateOperations.contains("export"));
            templateContext.put("genEdit", templateOperations.contains("get") && templateOperations.contains("set"));
            String content = render(templateContext, template, custom);
            artifacts.add(new Artifact(kind, template.language(), content, template.title()));
        }
        return List.copyOf(artifacts);
    }

    private static boolean appliesToOperations(String target, Set<String> operations) {
        return switch (target) {
            case "sql" -> true;
            case "hbuf_id" -> operations.contains("add");
            case "go_manage" -> operations.contains("add") || operations.contains("export");
            case "vue_list" -> operations.contains("list");
            case "vue_info" -> operations.contains("get") || operations.contains("add");
            default -> !operations.isEmpty();
        };
    }

    private static boolean usesDatabaseKey(Set<String> targets, Set<String> operations) {
        return targets.contains("vue_list") || targets.contains("vue_info") && operations.contains("get")
                || targets.contains("go_server") && operations.stream().anyMatch(Set.of("add", "get", "set")::contains)
                || targets.contains("hbuf_server") && operations.stream().anyMatch(Set.of("get", "set", "del", "status", "export")::contains);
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

    private static List<DatabaseField> databaseFields(Collection<HbufDataFieldElement> elements) {
        List<DatabaseField> fields = new ArrayList<>();
        for (HbufDataFieldElement element : elements) {
            var options = databaseOptions(element);
            String column = options.get("name");
            if (column == null || column.isBlank()) {
                column = sqlName(element.getName());
            }
            fields.add(new DatabaseField(element, column, "true".equals(options.get("key"))));
        }
        return fields;
    }

    private static List<HbufDataField> sqlFields(List<DatabaseField> databaseFields, Map<String, PsiNamedElement> sqlTypes) {
        Map<HbufEnumElement, String> enumComments = new LinkedHashMap<>();
        List<HbufDataField> fields = new ArrayList<>();
        Set<String> columns = new LinkedHashSet<>();
        for (var databaseField : databaseFields) {
            if (!columns.add(databaseField.column())) {
                throw new IllegalArgumentException("Duplicate SQL column '" + databaseField.column() + "'.");
            }
            var element = databaseField.element();
            var type = element.getTypeStatement();
            var comment = element.getComment();
            String fieldComment = comment == null ? "" : commentText(comment);
            var base = type.getTypeBase();
            String sqlType;
            String defaultValue;
            if (base != null && base.getIdentName() != null && sqlTypes.get(base.getName()) instanceof HbufEnumElement enumeration) {
                sqlType = "INT";
                defaultValue = "NOT NULL DEFAULT 0";
                String values = enumComments.computeIfAbsent(enumeration, HbufSqlEnums::describe);
                if (!values.isEmpty()) {
                    fieldComment = fieldComment.isEmpty() ? values : fieldComment + "; " + values;
                }
            } else {
                sqlType = getSqlType(type.getText());
                defaultValue = getDefaultValue(type.getText());
            }
            if (databaseField.key() && "NULL".equals(defaultValue)) {
                defaultValue = "NOT NULL";
            }
            fields.add(sqlField(databaseField.column(), sqlType, defaultValue, fieldComment));
        }
        if (!columns.contains("delete_time")) {
            fields.add(sqlField("delete_time", "timestamp(3)", "null", "删除时间"));
        }
        if (!columns.contains("is_deleted")) {
            fields.add(sqlField("is_deleted", "tinyint(1)", "default 0 not null", "是否删除"));
        }
        return fields;
    }

    private static HbufDataField sqlField(String name, String type, String defaultValue, String comment) {
        var field = new HbufDataField();
        field.setName(name);
        field.setSqlType(type);
        field.setDefaultValue(defaultValue);
        field.setComment(comment);
        return field;
    }

    private static String commentText(PsiElement comment) {
        return comment.getText().replaceFirst("//", "").trim();
    }

    private static Map<String, String> databaseOptions(PsiElement element) {
        Map<String, String> options = new LinkedHashMap<>();
        var group = PsiTreeUtil.getChildOfType(element, HbufAnnotationGroupElement.class);
        for (HbufAnnotationElement annotation : PsiTreeUtil.findChildrenOfAnyType(group, HbufAnnotationElement.class)) {
            if ("db".equals(annotation.getName())) {
                for (var field : annotation.getFields()) {
                    if (!field.getValues().isEmpty()) {
                        options.put(field.getName(), StringUtil.unquoteString(field.getValues().iterator().next()));
                    }
                }
                return options;
            }
        }
        return options;
    }

    private static String sqlTableName(HbufDataElement declaration) {
        String table = databaseOptions(declaration).getOrDefault("name", "").strip();
        if (table.isEmpty()) {
            return sqlName(declaration.getName());
        }
        var prefix = SQL_TABLE_PREFIX.matcher(table);
        if (!prefix.lookingAt()) {
            return table;
        }
        String quote = prefix.group("quote");
        String name = table.substring(prefix.end());
        if (name.equals(quote)) {
            name = sqlName(declaration.getName()) + quote;
        }
        return prefix.group("schema") + quote + name;
    }

    private static String sqlName(String name) {
        var result = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            if (character >= 'A' && character <= 'Z' && !result.isEmpty() && result.charAt(result.length() - 1) != '_') {
                result.append('_');
            }
            result.append(Character.toLowerCase(character));
        }
        return result.toString();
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

    private static String render(VelocityContext context, Template template, @Nullable String custom) {
        String source = custom == null ? readTemplate(template.resource()) : custom;
        var engine = custom == null ? ENGINE : PROJECT_TEMPLATE_ENGINE;
        String name = custom == null ? template.resource() : "project:" + template.kind();
        try {
            StringWriter writer = new StringWriter();
            engine.evaluate(context, writer, name, source);
            return StringUtil.convertLineSeparators(writer.toString());
        } catch (VelocityException e) {
            if (custom == null) {
                throw e;
            }
            throw new IllegalArgumentException("Custom template for " + template.title() + ": " + e.getMessage(), e);
        }
    }

    private static String readTemplate(String name) {
        try (InputStream stream = HbufCodeGenerator.class.getResourceAsStream("/templates/" + name)) {
            if (stream == null) {
                throw new IllegalStateException("Missing code generation template " + name);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read code generation template " + name, e);
        }
    }
}
