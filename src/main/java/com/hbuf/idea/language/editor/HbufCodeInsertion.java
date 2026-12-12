package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.hbuf.idea.language.generator.HbufCodeGenerator.Artifact;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.util.DiffUserDataKeys;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteIntentReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Action;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

public final class HbufCodeInsertion {
    public enum Status { INSERTED, CANCELLED, NO_TARGETS, NO_CHANGES }

    public record Result(Status status, List<String> files, List<String> pendingSaveFiles) {
        private Result(Status status) {
            this(status, List.of(), List.of());
        }
    }

    public static final class Generation {
        private final HbufFile source;
        private final String dataName;
        private final List<Artifact> artifacts;
        private final Map<String, String> templates;
        private final @Nullable Document document;
        private final @Nullable VirtualFile file;
        private final CharSequence sourceText;
        private final String sourcePath;

        private Generation(HbufFile source, String dataName, List<Artifact> artifacts, Map<String, String> templates,
                           @Nullable Document document) {
            this.source = source;
            this.dataName = dataName;
            this.artifacts = artifacts;
            this.templates = templates;
            this.document = document;
            file = source.getVirtualFile();
            sourceText = document == null ? source.getText() : document.getImmutableCharSequence();
            sourcePath = file == null ? source.getName() : file.getUrl();
        }

        public List<Artifact> artifacts() {
            return artifacts;
        }

        void checkSource() {
            // Refresh can change VFS/PSI stamps even when the content reviewed by the user is identical.
            if (!source.isValid() || (file != null && !file.isValid())
                    || !sourcePath.equals(file == null ? source.getName() : file.getUrl())
                    || !StringUtil.equals(sourceText, document == null ? source.getText() : document.getImmutableCharSequence())) {
                throw new IllegalArgumentException("The Hbuf source changed. Generate and review the code again.");
            }
            if (!templates.equals(HbufInsertionSettings.getInstance(source.getProject()).getTemplates())) {
                throw new IllegalArgumentException("Project templates changed. Generate and review the code again.");
            }
        }
    }

    private record Prepared(Map<String, String> destinations, List<HbufCodeInserter.Insertion> plan,
                            List<HbufCodeInserter.FileDiff> differences) {
    }

    private HbufCodeInsertion() {
    }

    /** Generates code from the committed source while the caller holds PSI read access. */
    public static Generation generate(HbufFile source, String dataName, @Nullable List<String> targets,
                                      @Nullable List<String> operations) {
        if (!source.isValid()) {
            throw new IllegalArgumentException("The Hbuf source file is no longer available.");
        }
        var manager = PsiDocumentManager.getInstance(source.getProject());
        Document document = manager.getDocument(source);
        if (document != null && !manager.isCommitted(document)) {
            throw new IllegalArgumentException("The Hbuf source is still being updated. Generate again after it is ready.");
        }
        var templates = HbufInsertionSettings.getInstance(source.getProject()).getTemplates();
        return new Generation(source, dataName, HbufCodeGenerator.generate(source, dataName, targets, operations, templates),
                templates, document);
    }

    public static CompletableFuture<Result> confirmAndInsert(Generation generation, @Nullable JComponent parent,
                                                              BooleanSupplier requested) {
        Project project = generation.source.getProject();
        var result = new CompletableFuture<Result>();
        BooleanSupplier active = () -> !result.isDone() && requested.getAsBoolean() && !project.isDisposed();
        if (!active.getAsBoolean()) {
            return CompletableFuture.completedFuture(new Result(Status.CANCELLED));
        }
        CompletableFuture.supplyAsync(() -> active.getAsBoolean() ? prepare(project, generation) : null,
                AppExecutorUtil.getAppExecutorService()).whenComplete((prepared, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure);
            } else if (prepared == null || !active.getAsBoolean()) {
                result.complete(new Result(Status.CANCELLED));
            } else {
                ApplicationManager.getApplication().invokeLater(() -> {
                    try {
                        result.complete(review(project, generation, prepared, parent, active));
                    } catch (RuntimeException exception) {
                        result.completeExceptionally(exception);
                    }
                }, ModalityState.nonModal());
            }
        });
        return result;
    }

    private static Prepared prepare(Project project, Generation generation) {
        ReadAction.runBlocking(generation::checkSource);
        var destinations = HbufInsertionSettings.getInstance(project).getDestinations();
        var plan = HbufCodeInserter.plan(generation.source, generation.dataName, generation.artifacts, destinations);
        return new Prepared(destinations, plan, HbufCodeInserter.differences(plan));
    }

    private static Result review(Project project, Generation generation, Prepared prepared, @Nullable JComponent parent,
                                 BooleanSupplier requested) {
        if (!requested.getAsBoolean()) {
            return new Result(Status.CANCELLED);
        }
        ReadAction.runBlocking(generation::checkSource);
        if (prepared.plan().isEmpty()) {
            return new Result(Status.NO_TARGETS);
        }
        boolean approved = showReview(project, parent, generation.dataName, prepared);
        boolean hasChanges = !prepared.differences().isEmpty();
        if (!requested.getAsBoolean() || (hasChanges && !approved)) {
            return new Result(Status.CANCELLED);
        }
        if (!prepared.destinations().equals(HbufInsertionSettings.getInstance(project).getDestinations())) {
            throw new IllegalArgumentException("Insertion settings changed. Review the generated code again.");
        }
        if (generation.file != null && generation.file.isValid() && generation.file.isInLocalFileSystem()) {
            WriteIntentReadAction.run(() -> VfsUtil.markDirtyAndRefresh(false, false, false, generation.file));
        }
        if (!hasChanges) {
            ReadAction.runBlocking(generation::checkSource);
            return new Result(Status.NO_CHANGES, List.of(), HbufCodeInserter.pendingSaves(prepared.plan()));
        }
        try {
            HbufCodeInserter.insert(project, prepared.plan(), () -> {
                if (!requested.getAsBoolean()) {
                    throw new CancellationException();
                }
                generation.checkSource();
            });
        } catch (CancellationException cancelled) {
            return new Result(Status.CANCELLED);
        }
        return new Result(Status.INSERTED, prepared.differences().stream().map(HbufCodeInserter.FileDiff::path).toList(),
                HbufCodeInserter.pendingSaves(prepared.plan()));
    }

    private static boolean showReview(Project project, @Nullable JComponent parent, String dataName, Prepared prepared) {
        var differences = prepared.differences();
        boolean hasChanges = !differences.isEmpty();
        var summary = new StringBuilder();
        for (var insertion : prepared.plan()) {
            if (!summary.isEmpty()) {
                summary.append("\n\n");
            }
            summary.append(insertion.artifact().title()).append('\n').append(insertion.path());
            if (!insertion.hasChanges()) {
                summary.append(" · No changes");
            } else if (insertion.createsFile()) {
                summary.append(" · Create new file");
            } else {
                var mergeKind = HbufCodeInserter.mergeKind(insertion.artifact().kind());
                String position = mergeKind != null ? mergeKind.summary : "Append at end of file";
                summary.append(" · ").append(position).append(" (line ").append(insertion.line()).append(')');
            }
            if (!insertion.skipped().isEmpty()) {
                summary.append("\nKept existing — ").append(String.join(", ", insertion.skipped()));
            }
        }

        JBTextArea details = new JBTextArea(summary.toString(), Math.min(prepared.plan().size() * 3, 15), 62);
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setCaretPosition(0);

        return new DialogWrapper(project, parent, true, DialogWrapper.IdeModalityType.IDE) {
            {
                if (hasChanges) {
                    setTitle("Insert Generated Code for " + dataName);
                    setOKButtonText("Insert Code");
                } else {
                    setTitle("No New Code for " + dataName);
                    setCancelButtonText("Close");
                }
                init();
            }

            @Override
            protected Action @NotNull [] createActions() {
                return hasChanges ? super.createActions() : new Action[]{getCancelAction()};
            }

            @Override
            protected JComponent createCenterPanel() {
                var scrollPane = new JBScrollPane(details);
                if (!hasChanges) {
                    return scrollPane;
                }
                var tabs = new JTabbedPane();
                tabs.addTab("Summary", scrollPane);
                var diffTab = new JPanel(new BorderLayout(JBUI.scale(8), JBUI.scale(8)));
                diffTab.setPreferredSize(new Dimension(JBUI.scale(760), JBUI.scale(430)));
                tabs.addTab("Changes", diffTab);
                tabs.addChangeListener(event -> {
                    if (tabs.getSelectedComponent() == diffTab && diffTab.getComponentCount() == 0) {
                        var diff = DiffManager.getInstance().createRequestPanel(project, getDisposable(), getWindow());
                        var paths = new JComboBox<>(differences.stream().map(HbufCodeInserter.FileDiff::path).toArray(String[]::new));
                        Runnable select = () -> {
                            var file = differences.get(paths.getSelectedIndex());
                            var contents = DiffContentFactory.getInstance();
                            var type = FileTypeManager.getInstance().getFileTypeByFileName(file.path());
                            var request = new SimpleDiffRequest(file.path(), contents.create(project, file.before(), type),
                                    contents.create(project, file.after(), type), "Before", "After");
                            request.putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true);
                            diff.setRequest(request);
                        };
                        paths.addActionListener(action -> select.run());
                        diffTab.add(paths, BorderLayout.NORTH);
                        diffTab.add(diff.getComponent(), BorderLayout.CENTER);
                        select.run();
                    }
                });
                return tabs;
            }
        }.showAndGet();
    }
}
