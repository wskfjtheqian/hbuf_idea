package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator.Artifact;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Action;
import javax.swing.JComponent;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Plans, reviews and applies generated output on the IDE event dispatch thread. */
public final class HbufCodeInsertion {
    public enum Status { INSERTED, CANCELLED, NO_TARGETS, NO_CHANGES }

    public record Result(Status status, List<String> files) {
    }

    private HbufCodeInsertion() {
    }

    public static Result confirmAndInsert(HbufFile source, String dataName, List<Artifact> artifacts,
                                          @Nullable JComponent parent, BooleanSupplier requested) {
        Project project = source.getProject();
        if (!requested.getAsBoolean() || project.isDisposed()) {
            return new Result(Status.CANCELLED, List.of());
        }
        if (!source.isValid()) {
            throw new IllegalArgumentException("The Hbuf source file is no longer available.");
        }
        var destinations = HbufInsertionSettings.getInstance(project).getDestinations();
        var plan = HbufCodeInserter.plan(source, dataName, artifacts, destinations);
        if (plan.isEmpty()) {
            return new Result(Status.NO_TARGETS, List.of());
        }
        if (!requested.getAsBoolean()) {
            return new Result(Status.CANCELLED, List.of());
        }
        boolean hasChanges = plan.stream().anyMatch(HbufCodeInserter.Insertion::hasChanges);
        boolean approved = showReview(project, parent, dataName, plan, hasChanges);
        if (!hasChanges) {
            return new Result(Status.NO_CHANGES, List.of());
        }
        if (!approved || !requested.getAsBoolean() || project.isDisposed()) {
            return new Result(Status.CANCELLED, List.of());
        }
        HbufCodeInserter.insert(project, plan);
        return new Result(Status.INSERTED, plan.stream().filter(HbufCodeInserter.Insertion::hasChanges)
                .map(HbufCodeInserter.Insertion::path).distinct().toList());
    }

    private static boolean showReview(Project project, @Nullable JComponent parent, String dataName,
                                      List<HbufCodeInserter.Insertion> plan, boolean hasChanges) {
        var summary = new StringBuilder();
        for (var insertion : plan) {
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

        JBTextArea details = new JBTextArea(summary.toString(), Math.min(plan.size() * 3, 15), 62);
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
                return new JBScrollPane(details);
            }
        }.showAndGet();
    }
}
