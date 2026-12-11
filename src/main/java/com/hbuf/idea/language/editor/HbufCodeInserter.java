package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.editor.CodeMerge.Change;
import com.hbuf.idea.language.generator.HbufCodeGenerator.Artifact;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteIntentReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.ReadonlyStatusHandler;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class HbufCodeInserter {
    enum MergeKind {
        SERVER("Append server code"),
        ENUM("Append enum items"),
        ROUTER("Append missing routes"),
        LANG("Merge missing language keys"),
        SQL("Append missing table definition");

        final String summary;

        MergeKind(String summary) {
            this.summary = summary;
        }
    }

    private sealed interface DestinationTarget permits Target, NewFile {
        String path();
    }

    private record Target(Path filePath, String path, VirtualFile file, Document document,
                          long fileStamp, long documentStamp, PendingText pending) implements DestinationTarget {
    }

    private record NewFile(HbufNewFiles.Output output, String path,
                           @Nullable Map<Path, GoSource> goSiblings) implements DestinationTarget {
    }

    record Insertion(DestinationTarget target, Artifact artifact, int line, boolean hasChanges, List<String> skipped) {
        String path() {
            return target.path();
        }

        boolean createsFile() {
            return target instanceof NewFile;
        }
    }

    record FileDiff(String path, String before, String after) {
    }

    private record GoSource(String diskText, String text) {
    }

    private static final class PendingText {
        private final String original;
        private final StringBuilder text;
        private final TreeMap<Integer, StringBuilder> additions = new TreeMap<>();
        private @Nullable Map<Path, GoSource> goSiblings;

        private PendingText(CharSequence text) {
            original = text.toString();
            this.text = new StringBuilder(original);
        }

        void add(Change change) {
            int offset = change.offset();
            text.insert(offset, change.text());
            // Keep each addition at its original document offset for validation and undo.
            int addedLength = 0;
            for (var addition : additions.entrySet()) {
                int start = addition.getKey() + addedLength;
                if (offset < start) {
                    break;
                }
                var content = addition.getValue();
                if (offset <= start + content.length()) {
                    content.insert(offset - start, change.text());
                    return;
                }
                addedLength += content.length();
            }
            additions.put(offset - addedLength, new StringBuilder(change.text()));
        }
    }

    private HbufCodeInserter() {
    }

    static @Nullable MergeKind mergeKind(String kind) {
        return switch (kind) {
            case "hbuf_server", "hbuf_manage", "go_manage" -> MergeKind.SERVER;
            case "hbuf_power", "hbuf_id" -> MergeKind.ENUM;
            case "vue_route" -> MergeKind.ROUTER;
            case "vue_lang" -> MergeKind.LANG;
            case "sql" -> MergeKind.SQL;
            default -> null;
        };
    }

    static boolean createsFile(String kind) {
        return switch (kind) {
            case "go_server", "vue_list", "vue_info" -> true;
            default -> false;
        };
    }

    static List<Insertion> plan(HbufFile source, String dataName, List<Artifact> artifacts, Map<String, String> destinations) {
        Project project = source.getProject();
        Path root = projectRoot(project);
        var paths = new HbufInsertionPaths(source, dataName);
        Map<Path, Target> targets = new LinkedHashMap<>();
        var newPaths = new LinkedHashSet<Path>();
        List<Insertion> plan = new ArrayList<>();
        for (Artifact artifact : artifacts) {
            String destination = destinations.get(artifact.kind());
            if (destination == null || artifact.content().isBlank()) {
                continue;
            }
            String configuredPath = paths.resolve(destination);
            if (createsFile(artifact.kind())) {
                Path path = HbufNewFiles.resolveLocation(root, configuredPath);
                if (newPaths.stream().anyMatch(planned -> planned.startsWith(path) || path.startsWith(planned))) {
                    throw new IllegalArgumentException("New file paths overlap at " + root.relativize(path) + ".");
                }
                newPaths.add(path);
                plan.add(planNewFile(root, path, root.relativize(path).toString(), artifact));
                continue;
            }
            Path path = resolvePath(root, configuredPath);
            Target target = targets.computeIfAbsent(path, realPath -> openTarget(root, realPath));
            ReadAction.runBlocking(() -> checkUnchanged(target));
            MergeKind kind = mergeKind(artifact.kind());
            if (kind == null) {
                throw new IllegalArgumentException("No insertion rule for " + artifact.kind());
            }
            plan.add(planMerge(project, target, artifact, kind, paths.packageName("go"), targets));
        }
        ReadAction.runBlocking(() -> targets.values().forEach(target ->
                target.pending().additions.keySet().forEach(offset -> checkGuardedPosition(target, offset))));
        return List.copyOf(plan);
    }

    private static Insertion planNewFile(Path root, Path file, String path, Artifact artifact) {
        Map<Path, GoSource> siblings = null;
        List<String> skipped = List.of();
        String content = artifact.content();
        if ("go_server".equals(artifact.kind())) {
            siblings = readGoSiblings(file, path);
            var merge = GoServerMerger.merge("", content, siblings.values().stream().map(GoSource::text).toList(), path);
            var result = new StringBuilder();
            for (Change change : merge.changes()) {
                result.append(change.text());
            }
            content = result.toString();
            skipped = merge.skipped();
        }
        var target = new NewFile(new HbufNewFiles.Output(file, content), path, siblings);
        if (!content.isEmpty() && HbufNewFiles.exists(file)) {
            var existing = openTarget(root, resolvePath(root, path));
            if (!existing.filePath().equals(file) || !existing.pending().original.equals(content)) {
                throw new IllegalArgumentException("The output file " + path
                        + " already exists with different content. Choose a different path or review the existing file.");
            }
            return new Insertion(existing, artifact, 1, false, List.of("matching output already exists"));
        }
        return new Insertion(target, artifact, 1, !content.isEmpty(), skipped);
    }

    private static Insertion planMerge(Project project, Target target, Artifact artifact, MergeKind kind,
                                       @Nullable String packageName, Map<Path, Target> targets) {
        String original = target.pending().text.toString();
        CodeMerge merge = switch (kind) {
            case SERVER -> "go".equals(artifact.language())
                    ? mergeGoServer(target, original, artifact.content(), targets)
                    : ReadAction.computeBlocking(() -> HbufServerMerger.merge(project, original, artifact.content(), target.path()));
            case ENUM -> ReadAction.computeBlocking(() -> HbufEnumMerger.merge(project, original, artifact.content(), target.path()));
            case ROUTER -> VueRouterMerger.merge(original, artifact.content(), packageName, target.path());
            case LANG -> VueLangMerger.merge(original, artifact.content(), target.path());
            case SQL -> HbufSqlMerger.merge(original, artifact.content(), target.path());
        };
        var changes = new ArrayList<>(merge.changes());
        changes.sort(Comparator.comparingInt(Change::offset));
        int line = 0;
        if (!changes.isEmpty()) {
            int offset = changes.get(changes.size() - 1).offset();
            line = insertionLine(original, offset);
            for (int i = changes.size() - 1; i >= 0; i--) {
                target.pending().add(changes.get(i));
            }
        }
        return new Insertion(target, artifact, line, !changes.isEmpty(), merge.skipped());
    }

    private static CodeMerge mergeGoServer(Target target, String existing, String generated, Map<Path, Target> targets) {
        if (target.pending().goSiblings == null) {
            target.pending().goSiblings = readGoSiblings(target.filePath(), target.path());
        }
        List<String> siblingSources = new ArrayList<>();
        target.pending().goSiblings.forEach((path, sibling) -> {
            Target planned = targets.get(path);
            siblingSources.add(planned == null ? sibling.text() : planned.pending().text.toString());
        });
        return GoServerMerger.merge(existing, generated, siblingSources, target.path());
    }

    private static Map<Path, GoSource> readGoSiblings(Path filePath, String displayPath) {
        Path directory = filePath.getParent();
        if (Files.notExists(directory)) {
            return Map.of();
        }
        try (var files = Files.list(directory)) {
            var sources = new LinkedHashMap<Path, GoSource>();
            var documents = FileDocumentManager.getInstance();
            for (Path path : files.sorted().toList()) {
                String name = path.getFileName().toString();
                if (!name.endsWith(".go") || name.endsWith("_test.go") || path.equals(filePath)
                        || !Files.isRegularFile(path)) {
                    continue;
                }
                String diskText = Files.readString(path);
                String text = ReadAction.computeBlocking(() -> {
                    VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(path);
                    Document document = file == null ? null : documents.getCachedDocument(file);
                    return document != null && documents.isDocumentUnsaved(document) ? document.getText() : diskText;
                });
                sources.put(path, new GoSource(diskText, text));
            }
            return sources;
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not check Go declarations near " + displayPath, e);
        }
    }

    static List<FileDiff> differences(List<Insertion> plan) {
        Map<String, FileDiff> differences = new LinkedHashMap<>();
        for (Insertion insertion : plan) {
            if (!insertion.hasChanges()) {
                continue;
            }
            differences.computeIfAbsent(insertion.path(), path -> {
                if (insertion.target() instanceof Target target) {
                    return new FileDiff(path, target.pending().original, target.pending().text.toString());
                }
                var output = ((NewFile) insertion.target()).output();
                return new FileDiff(path, "", output.content());
            });
        }
        return List.copyOf(differences.values());
    }

    static List<String> pendingSaves(List<Insertion> plan) {
        var documents = FileDocumentManager.getInstance();
        return ReadAction.computeBlocking(() -> plan.stream().map(Insertion::target)
                .filter(target -> target instanceof Target existing && documents.isDocumentUnsaved(existing.document()))
                .map(DestinationTarget::path).distinct().toList());
    }

    static void insert(Project project, List<Insertion> plan, Runnable checkSource) {
        var reviewedTargets = new LinkedHashSet<Target>();
        var targets = new LinkedHashSet<Target>();
        List<NewFile> newFiles = new ArrayList<>();
        for (Insertion insertion : plan) {
            if (insertion.target() instanceof Target target) {
                reviewedTargets.add(target);
                if (insertion.hasChanges()) {
                    targets.add(target);
                }
            } else if (insertion.hasChanges() && insertion.target() instanceof NewFile newFile) {
                newFiles.add(newFile);
            }
        }
        if (targets.isEmpty() && newFiles.isEmpty()) {
            return;
        }

        Path root = projectRoot(project);
        for (Target target : reviewedTargets) {
            if (!resolvePath(root, target.path()).equals(target.filePath())) {
                throw changedTarget(target);
            }
        }
        VirtualFile[] reviewedFiles = reviewedTargets.stream().map(Target::file).toArray(VirtualFile[]::new);
        VirtualFile[] changedFiles = targets.stream().map(Target::file).toArray(VirtualFile[]::new);
        // Swing button callbacks can run on the EDT without the write-intent lock.
        WriteIntentReadAction.run(() -> {
            if (reviewedFiles.length != 0) {
                VfsUtil.markDirtyAndRefresh(false, false, false, reviewedFiles);
                reviewedTargets.forEach(HbufCodeInserter::checkUnchanged);
            }
            if (changedFiles.length != 0 && !ReadonlyStatusHandler.ensureFilesWritable(project, changedFiles)) {
                throw new IllegalArgumentException("One or more insertion files are read-only.");
            }
            for (Target target : reviewedTargets) {
                checkGoSiblings(target.filePath(), target.path(), target.pending().goSiblings);
            }
            for (NewFile newFile : newFiles) {
                if (!HbufNewFiles.resolve(root, newFile.path()).equals(newFile.output().path())) {
                    throw new IllegalArgumentException("The new file location changed. Review " + newFile.path() + " again.");
                }
                checkGoSiblings(newFile.output().path(), newFile.path(), newFile.goSiblings());
            }

            List<HbufNewFiles.Output> outputs = newFiles.stream().map(NewFile::output).toList();
            WriteCommandAction.writeCommandAction(project).withName("Insert Generated Hbuf Code").withGlobalUndo()
                    .run(() -> {
                        checkSource.run();
                        reviewedTargets.forEach(HbufCodeInserter::checkUnchanged);
                        HbufNewFiles.createAll(project, outputs, () -> insertIntoExisting(targets));
                    });
        });
    }

    private static void checkGoSiblings(Path file, String path, @Nullable Map<Path, GoSource> siblings) {
        if (siblings != null && !siblings.equals(readGoSiblings(file, path))) {
            throw new IllegalArgumentException("Go declarations near " + path + " changed. Review the insertion again.");
        }
    }

    private static void insertIntoExisting(Iterable<Target> targets) {
        for (Target target : targets) {
            checkUnchanged(target);
            if (!target.file().isWritable() || !target.document().isWritable()) {
                throw new IllegalArgumentException("The insertion file is read-only: " + target.path());
            }
            for (int offset : target.pending().additions.keySet()) {
                checkGuardedPosition(target, offset);
            }
        }
        for (Target target : targets) {
            target.pending().additions.descendingMap().forEach((offset, text) -> target.document().insertString(offset, text));
        }
    }

    static Path resolvePath(Project project, String path) {
        return resolvePath(projectRoot(project), path);
    }

    static Path resolveNewPath(Project project, String path) {
        return HbufNewFiles.resolveLocation(projectRoot(project), path);
    }

    private static Path projectRoot(Project project) {
        String basePath = project.getBasePath();
        if (basePath == null) {
            throw new IllegalArgumentException("The open project has no base directory.");
        }
        try {
            return Path.of(basePath).toRealPath();
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not resolve the project directory.", e);
        }
    }

    private static Path resolvePath(Path root, String path) {
        try {
            Path file = root.resolve(Path.of(path)).toRealPath();
            if (!file.startsWith(root)) {
                throw new IllegalArgumentException("The insertion file must be inside the project: " + path);
            }
            if (!Files.isRegularFile(file)) {
                throw new IllegalArgumentException("Choose an existing file for insertion: " + path);
            }
            return file;
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException("Invalid insertion file path: " + path, e);
        } catch (NoSuchFileException e) {
            throw new IllegalArgumentException("Insertion file not found: " + path, e);
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not resolve insertion file: " + path, e);
        }
    }

    private static Target openTarget(Path root, Path filePath) {
        String path = root.relativize(filePath).toString();
        var system = LocalFileSystem.getInstance();
        VirtualFile file = ApplicationManager.getApplication().isDispatchThread()
                ? WriteIntentReadAction.compute(() -> system.refreshAndFindFileByNioFile(filePath))
                : system.refreshAndFindFileByNioFile(filePath);
        if (file == null) {
            throw new IllegalArgumentException("Insertion file not found: " + path);
        }
        return ReadAction.computeBlocking(() -> {
            FileDocumentManager manager = FileDocumentManager.getInstance();
            Document document = file.getFileType().isBinary() ? null : manager.getDocument(file);
            if (document == null || manager.isPartialPreviewOfALargeFile(document)) {
                throw new IllegalArgumentException("Choose an editable text file for insertion: " + path);
            }
            return new Target(filePath, path, file, document, file.getModificationStamp(), document.getModificationStamp(),
                    new PendingText(document.getImmutableCharSequence()));
        });
    }

    private static int insertionLine(CharSequence text, int offset) {
        int line = needsLeadingNewline(text, offset) ? 2 : 1;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static boolean needsLeadingNewline(CharSequence text, int offset) {
        return offset > 0 && text.charAt(offset - 1) != '\n';
    }

    private static void checkUnchanged(Target target) {
        VirtualFile file = target.file();
        Document document = target.document();
        if (!file.isValid() || !target.filePath().equals(file.toNioPath())
                || file.getModificationStamp() != target.fileStamp()
                || document.getModificationStamp() != target.documentStamp()
                || !file.equals(FileDocumentManager.getInstance().getFile(document))) {
            throw changedTarget(target);
        }
    }

    private static IllegalArgumentException changedTarget(Target target) {
        return new IllegalArgumentException("The insertion file changed. Review the insert again: " + target.path());
    }

    private static void checkGuardedPosition(Target target, int offset) {
        if (target.document().getRangeGuard(offset, offset) != null) {
            throw new IllegalArgumentException("The insertion position is read-only in " + target.path());
        }
    }
}
