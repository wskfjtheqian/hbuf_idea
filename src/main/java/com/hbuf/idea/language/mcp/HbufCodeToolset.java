package com.hbuf.idea.language.mcp;

import com.hbuf.idea.language.editor.HbufCodeInsertion;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.mcpserver.McpCallInfoKt;
import com.intellij.mcpserver.McpTool;
import com.intellij.mcpserver.McpToolCallResult;
import com.intellij.mcpserver.McpToolCategory;
import com.intellij.mcpserver.McpToolDescriptor;
import com.intellij.mcpserver.McpToolSchema;
import com.intellij.mcpserver.McpToolsProvider;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiManager;
import com.intellij.util.concurrency.AppExecutorUtil;
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.future.FutureKt;
import kotlinx.serialization.json.JsonArray;
import kotlinx.serialization.json.JsonElement;
import kotlinx.serialization.json.JsonNull;
import kotlinx.serialization.json.JsonObject;
import kotlinx.serialization.json.JsonPrimitive;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.concurrency.Promises;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static kotlinx.serialization.json.JsonElementKt.JsonPrimitive;

public final class HbufCodeToolset implements McpToolsProvider {
    private static final Logger LOG = Logger.getInstance(HbufCodeToolset.class);
    private final List<McpTool> tools = createTools();

    @Override
    public @NotNull List<McpTool> getTools() {
        return tools;
    }

    private static List<McpTool> createTools() {
        List<McpTool> registered = new ArrayList<>();
        for (Mode mode : Mode.values()) {
            try {
                registered.add(new CodeTool(mode));
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOG.warn("Could not register " + mode.toolName + " with this version of the IntelliJ MCP Server", exception);
            }
        }
        return List.copyOf(registered);
    }

    private enum Mode {
        GENERATE("hbuf_generate_code", "Generate Hbuf code",
                "Generate Hbuf, Go, Vue, or SQL source from a data declaration in a project file. "
                        + "Returns source artifacts without editing the project."),
        INSERT("hbuf_insert_code", "Insert generated Hbuf code",
                "Create or merge original generated Hbuf, Go, Vue, or SQL code using the project's Hbuf insertion settings. "
                        + "Use this tool to apply the generator's output directly. "
                        + "Requires confirmation in the desktop IDE. Returns the outcome and written paths.");

        final String toolName;
        final String title;
        final String description;

        Mode(String toolName, String title, String description) {
            this.toolName = toolName;
            this.title = title;
            this.description = description;
        }
    }

    private static final class CodeTool implements McpTool {
        private static final String CATEGORY = HbufCodeToolset.class.getName();
        private final Mode mode;
        private final McpToolDescriptor descriptor;

        private CodeTool(Mode mode) throws ReflectiveOperationException {
            this.mode = mode;
            var schema = new McpToolSchema(new JsonObject(Map.of(
                        "projectPath", stringParameter("Absolute path to the open IDEA project."),
                        "file", stringParameter("Path to the .hbuf file relative to the open project."),
                        "dataName", stringParameter("Exact name of the data declaration."),
                        "targets", stringListParameter("Omit to generate all output kinds. "
                                + "Supported kinds: hbuf_server, hbuf_manage, hbuf_power, hbuf_id, go_server, "
                                + "go_manage, vue_list, vue_info, vue_route, vue_lang, sql."),
                        "operations", stringListParameter("Omit to enable all operations or pass [] to enable none. "
                                + "Supported operations: list, export, add, get, set, del, status.")
            )), Set.of("file", "dataName"), Map.of(), McpToolSchema.DEFAULT_DEFINITIONS_PATH);
            descriptor = createDescriptor(mode, schema);
        }

        // Build 263 added optional display fields to both constructors.
        private static McpToolDescriptor createDescriptor(Mode mode, McpToolSchema schema) throws ReflectiveOperationException {
            McpToolCategory category;
            try {
                category = McpToolCategory.class.getConstructor(
                        String.class, String.class, boolean.class, boolean.class, String.class, String.class
                ).newInstance("Hbuf", CATEGORY, false, false, null, null);
            } catch (NoSuchMethodException ignored) {
                category = McpToolCategory.class.getConstructor(
                        String.class, String.class, boolean.class, boolean.class
                ).newInstance("Hbuf", CATEGORY, false, false);
            }

            String qualifiedName = CATEGORY + "." + mode.toolName;
            var annotations = mode == Mode.GENERATE ? new ToolAnnotations(null, true, null, null, null)
                    : new ToolAnnotations(null, false, false, false, false);
            try {
                return McpToolDescriptor.class.getConstructor(
                        String.class, String.class, String.class, String.class, McpToolCategory.class,
                        String.class, McpToolSchema.class, McpToolSchema.class, ToolAnnotations.class
                ).newInstance(mode.toolName, mode.title, mode.description, null, category, qualifiedName, schema, null, annotations);
            } catch (NoSuchMethodException ignored) {
                return McpToolDescriptor.class.getConstructor(
                        String.class, String.class, String.class, McpToolCategory.class,
                        String.class, McpToolSchema.class, McpToolSchema.class, ToolAnnotations.class
                ).newInstance(mode.toolName, mode.title, mode.description, category, qualifiedName, schema, null, annotations);
            }
        }

        @Override
        public @NotNull McpToolDescriptor getDescriptor() {
            return descriptor;
        }

        @Override
        public Object call(@NotNull JsonObject arguments, @NotNull Continuation<? super McpToolCallResult> continuation) {
            Project project = McpCallInfoKt.getProject(continuation.getContext());
            try {
                String file = requireString(arguments.get("file"), "file");
                String dataName = requireString(arguments.get("dataName"), "dataName");
                List<String> targets = getStringList(arguments, "targets");
                List<String> operations = getStringList(arguments, "operations");
                var application = ApplicationManager.getApplication();
                if (mode == Mode.INSERT && application.isHeadlessEnvironment()) {
                    return McpToolCallResult.Companion.error(
                            "hbuf_insert_code requires a desktop IDE window for confirmation.", null);
                }
                var executor = AppExecutorUtil.getAppExecutorService();
                var result = new CompletableFuture<McpToolCallResult>();
                CompletableFuture.supplyAsync(() -> findSource(project, file), executor)
                        .thenCompose(source -> Promises.asCompletableFuture(
                                ReadAction.nonBlocking(() -> generate(project, source, file, dataName, targets, operations))
                                        .withDocumentsCommitted(project)
                                        .expireWith(project)
                                        .submit(executor)))
                        .handle((generated, failure) -> {
                            if (failure != null) {
                                completeFailure(result, failure);
                            } else if (!result.isDone()) {
                                if (mode == Mode.INSERT) {
                                    reviewInsertion(generated, result);
                                } else {
                                    result.complete(generatedResult(generated));
                                }
                            }
                            return null;
                        }).exceptionally(failure -> {
                            completeFailure(result, failure);
                            return null;
                        });
                return FutureKt.await(result, continuation);
            } catch (IllegalArgumentException error) {
                return errorResult(error);
            }
        }
    }

    private static JsonObject stringParameter(String description) {
        return new JsonObject(Map.of("type", JsonPrimitive("string"), "description", JsonPrimitive(description)));
    }

    private static JsonObject stringListParameter(String description) {
        return new JsonObject(Map.of(
                "type", JsonPrimitive("array"),
                "items", new JsonObject(Map.of("type", JsonPrimitive("string"))),
                "description", JsonPrimitive(description)
        ));
    }

    private static String requireString(JsonElement element, String name) {
        if (element instanceof JsonPrimitive primitive && primitive.isString()) {
            return primitive.getContent();
        }
        throw new IllegalArgumentException("Expected a string for " + name + ".");
    }

    private static @Nullable List<String> getStringList(JsonObject arguments, String name) {
        JsonElement element = arguments.get(name);
        if (element == null || element == JsonNull.INSTANCE) {
            return null;
        }
        if (element instanceof JsonArray array) {
            return array.stream().map(item -> requireString(item, name + " item")).toList();
        }
        throw new IllegalArgumentException("Expected a list of strings for " + name + ".");
    }

    private static VirtualFile findSource(Project project, String file) {
        String projectDirectory = project.getBasePath();
        if (projectDirectory == null) {
            throw new IllegalArgumentException("The open project has no base directory.");
        }
        Path relativePath;
        try {
            relativePath = Path.of(file.replace('\\', '/')).normalize();
        } catch (InvalidPathException ignored) {
            throw new IllegalArgumentException("Invalid Hbuf source path: " + file);
        }
        if (relativePath.isAbsolute() || relativePath.startsWith("..") || relativePath.toString().isEmpty()) {
            throw new IllegalArgumentException("Use a source path relative to the open project directory.");
        }

        Path source;
        try {
            Path root = Path.of(projectDirectory).toRealPath();
            source = root.resolve(relativePath).toRealPath();
            if (!source.startsWith(root)) {
                throw new IllegalArgumentException("The Hbuf source file must be inside the open project directory.");
            }
        } catch (NoSuchFileException ignored) {
            throw new IllegalArgumentException("Hbuf source file not found: " + file);
        } catch (IOException error) {
            throw new IllegalArgumentException("Could not resolve Hbuf source path: " + file, error);
        }

        VirtualFile virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source);
        if (virtualFile == null) {
            throw new IllegalArgumentException("Hbuf source file not found: " + file);
        }
        return virtualFile;
    }

    private static HbufCodeInsertion.Generation generate(Project project, VirtualFile source, String file, String dataName,
                                                          @Nullable List<String> targets, @Nullable List<String> operations) {
        if (!(PsiManager.getInstance(project).findFile(source) instanceof HbufFile hbufFile)) {
            throw new IllegalArgumentException("Expected an Hbuf source file: " + file);
        }
        return HbufCodeInsertion.generate(hbufFile, dataName, targets, operations);
    }

    private static McpToolCallResult generatedResult(HbufCodeInsertion.Generation generated) {
        var artifacts = generated.artifacts().stream()
                .map(artifact -> new JsonObject(Map.of(
                        "kind", JsonPrimitive(artifact.kind()),
                        "language", JsonPrimitive(artifact.language()),
                        "content", JsonPrimitive(artifact.content())
                )))
                .toList();
        var result = new JsonObject(Map.of("artifacts", new JsonArray(artifacts)));
        return McpToolCallResult.Companion.text(result.toString(), result);
    }

    private static void reviewInsertion(HbufCodeInsertion.Generation generated, CompletableFuture<McpToolCallResult> result) {
        HbufCodeInsertion.confirmAndInsert(generated, null, () -> !result.isDone()).whenComplete((outcome, failure) -> {
            if (failure != null) {
                completeFailure(result, failure);
                return;
            }
            String message = switch (outcome.status()) {
                case INSERTED -> outcome.pendingSaveFiles().isEmpty() ? "Inserted generated code."
                        : "Inserted generated code in the IDE. Save the listed files before running tools that read from disk.";
                case CANCELLED -> "Insertion cancelled.";
                case NO_TARGETS -> "Set target paths in the project's Hbuf Code Insertion Settings.";
                case NO_CHANGES -> outcome.pendingSaveFiles().isEmpty() ? "The configured targets require no changes."
                        : "The configured targets already match in the IDE. Save the listed files before running tools that read from disk.";
            };
            var payload = new JsonObject(Map.of(
                    "status", JsonPrimitive(outcome.status().name().toLowerCase(Locale.ROOT)),
                    "message", JsonPrimitive(message),
                    "files", stringArray(outcome.files()),
                    "pendingSaveFiles", stringArray(outcome.pendingSaveFiles())
            ));
            result.complete(McpToolCallResult.Companion.text(payload.toString(), payload));
        }).exceptionally(failure -> {
            completeFailure(result, failure);
            return null;
        });
    }

    private static JsonArray stringArray(List<String> values) {
        return new JsonArray(values.stream().map(value -> (JsonElement) JsonPrimitive(value)).toList());
    }

    private static void completeFailure(CompletableFuture<McpToolCallResult> result, Throwable failure) {
        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
        if (cause instanceof IllegalArgumentException error) {
            result.complete(errorResult(error));
        } else {
            result.completeExceptionally(cause);
        }
    }

    private static McpToolCallResult errorResult(IllegalArgumentException error) {
        return McpToolCallResult.Companion.error(error.getMessage(), null);
    }
}
