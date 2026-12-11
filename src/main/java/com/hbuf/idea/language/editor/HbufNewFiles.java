package com.hbuf.idea.language.editor;

import com.intellij.openapi.application.WriteIntentReadAction;
import com.intellij.openapi.command.undo.DocumentReference;
import com.intellij.openapi.command.undo.GlobalUndoableAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.command.undo.UnexpectedUndoException;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

final class HbufNewFiles {
    record Output(Path path, String content) {
    }

    private record Created(Path path, BasicFileAttributes attributes) {
        boolean stillOwnsFile() throws IOException {
            var current = readAttributes(path);
            if (current == null || current.isSymbolicLink() || current.isDirectory() != attributes.isDirectory()) {
                return false;
            }
            Object fileKey = attributes.fileKey();
            return fileKey != null ? fileKey.equals(current.fileKey())
                    : current.fileKey() == null && current.creationTime().equals(attributes.creationTime());
        }
    }

    private HbufNewFiles() {
    }

    static Path resolve(Path root, String configuredPath) {
        Path path = resolveLocation(root, configuredPath);
        try {
            checkAbsent(path);
            return path;
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not inspect the new file path " + configuredPath, e);
        }
    }

    static Path resolveLocation(Path root, String configuredPath) {
        try {
            if (configuredPath.isBlank() || configuredPath.endsWith("/")
                    || configuredPath.endsWith(File.separator)) {
                throw new IllegalArgumentException("Enter a new file name in the output path.");
            }
            Path path = root.resolve(Path.of(configuredPath)).normalize();
            checkInsideProject(root, path, configuredPath);
            Path ancestor = existingDirectory(path);
            Path resolved = ancestor.toRealPath().resolve(ancestor.relativize(path));
            checkInsideProject(root, resolved, configuredPath);
            return resolved;
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException("Invalid new file path " + configuredPath, e);
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not resolve the new file path " + configuredPath, e);
        }
    }

    static boolean exists(Path path) {
        try {
            return readAttributes(path) != null;
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not inspect " + path, e);
        }
    }

    static void createAll(Project project, List<Output> outputs, Runnable afterCreation) {
        if (outputs.isEmpty()) {
            afterCreation.run();
            return;
        }
        var created = new ArrayList<Created>();
        var creationUndo = new CreationUndo(List.copyOf(outputs), created);
        try {
            createOutputs(outputs, created);
            refresh(created, true);
            afterCreation.run();
            UndoManager.getInstance(project).undoableActionPerformed(creationUndo);
        } catch (IOException | RuntimeException e) {
            rollback(created, e);
            if (e instanceof IllegalArgumentException inputError) {
                throw inputError;
            }
            throw new IllegalArgumentException("Could not create the generated files. " + e.getMessage(), e);
        }
    }

    private static void checkInsideProject(Path root, Path path, String configuredPath) {
        if (!path.startsWith(root) || path.equals(root)) {
            throw new IllegalArgumentException("The new file must be inside the project. " + configuredPath);
        }
    }

    private static void checkAbsent(Path file) throws IOException {
        if (readAttributes(file) != null) {
            throw new IllegalArgumentException(file + " already exists. Choose a new file path.");
        }
    }

    private static Path existingDirectory(Path file) throws IOException {
        for (Path directory = file.getParent(); directory != null; directory = directory.getParent()) {
            var attributes = readAttributes(directory);
            if (attributes != null) {
                if (!attributes.isDirectory() && !Files.isDirectory(directory)) {
                    throw new IllegalArgumentException(directory + " must be a folder to create the new file.");
                }
                return directory;
            }
        }
        throw new NoSuchFileException(file.toString());
    }

    private static @Nullable BasicFileAttributes readAttributes(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        } catch (NoSuchFileException ignored) {
            return null;
        }
    }

    private static void checkCanonicalDirectory(Path directory) throws IOException {
        if (!directory.toRealPath().equals(directory) || !Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("The output folder changed. Review the new file path " + directory);
        }
    }

    private static void createOutputs(List<Output> outputs, List<Created> created) throws IOException {
        var paths = new HashSet<Path>();
        for (Output output : outputs) {
            if (!paths.add(output.path())) {
                throw new IllegalArgumentException("Multiple outputs use the same new file path. " + output.path());
            }
            checkAbsent(output.path());
            checkCanonicalDirectory(existingDirectory(output.path()));
        }
        for (Output output : outputs) {
            for (Path parent = output.path().getParent(); parent != null; parent = parent.getParent()) {
                if (paths.contains(parent)) {
                    throw new IllegalArgumentException("An output path is also used as a folder. " + parent);
                }
            }
        }

        for (Output output : outputs) {
            Path file = output.path();
            Path ancestor = existingDirectory(file);
            checkCanonicalDirectory(ancestor);
            if (!ancestor.equals(file.getParent())) {
                Path directory = ancestor;
                for (Path component : ancestor.relativize(file.getParent())) {
                    checkCanonicalDirectory(directory);
                    directory = directory.resolve(component);
                    Files.createDirectory(directory);
                    created.add(new Created(directory, Files.readAttributes(directory, BasicFileAttributes.class, NOFOLLOW_LINKS)));
                }
            }
            checkCanonicalDirectory(file.getParent());
            // CREATE_NEW checks absence and creates the file atomically against other writers.
            try (var stream = Files.newOutputStream(file, CREATE_NEW, WRITE)) {
                created.add(new Created(file, Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS)));
                stream.write(output.content().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static void refresh(List<Created> created, boolean findNewFiles) {
        var fileSystem = LocalFileSystem.getInstance();
        if (findNewFiles) {
            for (Created entry : created) {
                if (!entry.attributes().isDirectory()) {
                    fileSystem.refreshAndFindFileByNioFile(entry.path());
                }
            }
        } else {
            var folders = new LinkedHashSet<VirtualFile>();
            for (Created entry : created) {
                Path parent = entry.path().getParent();
                if (Files.isDirectory(parent, NOFOLLOW_LINKS)) {
                    VirtualFile folder = fileSystem.findFileByNioFile(parent);
                    if (folder != null) {
                        folders.add(folder);
                    }
                }
            }
            VfsUtil.markDirtyAndRefresh(false, false, true, folders.toArray(VirtualFile[]::new));
        }
    }

    private static void rollback(List<Created> created, Throwable failure) {
        for (int i = created.size() - 1; i >= 0; i--) {
            try {
                deleteOwned(created.get(i));
            } catch (IOException | RuntimeException e) {
                failure.addSuppressed(e);
            }
        }
        try {
            refresh(created, false);
        } catch (RuntimeException e) {
            failure.addSuppressed(e);
        }
    }

    private static void deleteOwned(Created entry) throws IOException {
        checkCanonicalDirectory(entry.path().getParent());
        if (entry.stillOwnsFile()) {
            try {
                Files.deleteIfExists(entry.path());
            } catch (DirectoryNotEmptyException ignored) {
                // A generated folder may now also contain files created elsewhere.
            }
        }
    }

    private static final class CreationUndo extends GlobalUndoableAction {
        private final List<Output> outputs;
        private final List<Created> created;

        private CreationUndo(List<Output> outputs, List<Created> created) {
            super(new DocumentReference[0]);
            this.outputs = outputs;
            this.created = created;
        }

        @Override
        public void undo() throws UnexpectedUndoException {
            WriteIntentReadAction.runThrowable(() -> {
                try {
                    int index = 0;
                    for (Created entry : created) {
                        if (!entry.attributes().isDirectory()) {
                            Output output = outputs.get(index++);
                            checkCanonicalDirectory(entry.path().getParent());
                            if (!entry.stillOwnsFile() || hasUnsavedChanges(entry.path())
                                    || !Files.readString(entry.path(), StandardCharsets.UTF_8).equals(output.content())) {
                                throw new UnexpectedUndoException("The generated file changed. " + entry.path());
                            }
                        }
                    }
                    for (int i = created.size() - 1; i >= 0; i--) {
                        deleteOwned(created.get(i));
                    }
                    refresh(created, false);
                } catch (IOException | IllegalArgumentException e) {
                    throw new UnexpectedUndoException("Could not undo file creation. " + e.getMessage());
                }
            });
        }

        @Override
        public void redo() throws UnexpectedUndoException {
            WriteIntentReadAction.runThrowable(() -> {
                created.clear();
                try {
                    createOutputs(outputs, created);
                    refresh(created, true);
                } catch (IOException | RuntimeException e) {
                    rollback(created, e);
                    throw new UnexpectedUndoException("Could not recreate the generated files. " + e.getMessage());
                }
            });
        }

        private static boolean hasUnsavedChanges(Path path) {
            VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(path);
            var documents = FileDocumentManager.getInstance();
            var document = file == null ? null : documents.getCachedDocument(file);
            return document != null && documents.isDocumentUnsaved(document);
        }
    }
}
