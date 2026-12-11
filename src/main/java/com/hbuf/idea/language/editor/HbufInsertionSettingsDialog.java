package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.util.LinkedHashMap;
import java.util.Map;

final class HbufInsertionSettingsDialog extends DialogWrapper {
    private final Project project;
    private final HbufInsertionSettings settings;
    private final Map<String, DestinationFields> fields = new LinkedHashMap<>();

    HbufInsertionSettingsDialog(Project project, JComponent parent) {
        super(project, parent, true, IdeModalityType.IDE);
        this.project = project;
        settings = HbufInsertionSettings.getInstance(project);
        setTitle("Code Insertion Settings");
        setOKButtonText("Save");
        init();
    }

    @Override
    protected JComponent createCenterPanel() {
        JPanel rows = new JPanel(new GridBagLayout());
        Map<String, String> destinations = settings.getDestinations();
        addSection(rows, "New Files", 0);
        addCell(rows, new JBLabel("Generated Code"), 0, 1);
        addCell(rows, new JBLabel("New File Path"), 1, 1);
        int row = addDestinations(rows, destinations, 2, true);

        addSection(rows, "Existing Files", row++);
        addCell(rows, new JBLabel("Generated Code"), 0, row);
        addCell(rows, new JBLabel("Target File"), 1, row++);
        addDestinations(rows, destinations, row, false);

        JBScrollPane scroll = new JBScrollPane(rows);
        scroll.setBorder(JBUI.Borders.empty());
        JPanel content = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        content.add(new JBLabel("""
                <html>Leave a path empty to skip an output. Use a fixed path or a project-wide template.<br>
                Example <code>manage/src/views/${goPackage}/${dataName}ListView.vue</code></html>
                """), BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        return content;
    }

    private int addDestinations(JPanel rows, Map<String, String> destinations, int row, boolean newFiles) {
        for (var target : HbufCodeGenerator.targetTitles().entrySet()) {
            String kind = target.getKey();
            if (HbufCodeInserter.createsFile(kind) != newFiles) {
                continue;
            }
            DestinationFields destination = new DestinationFields(kind, target.getValue(), destinations.get(kind), newFiles);
            fields.put(kind, destination);
            JBLabel label = new JBLabel(destination.title);
            label.setLabelFor(destination.path.getTextField());
            addCell(rows, label, 0, row);
            addCell(rows, destination.path, 1, row);
            row++;
        }
        return row;
    }

    private static void addSection(JPanel rows, String title, int row) {
        JBLabel heading = new JBLabel(title).withFont(JBUI.Fonts.label().asBold());
        if (row > 0) {
            heading.setBorder(JBUI.Borders.emptyTop(10));
        }
        addCell(rows, heading, 0, row, 2);
    }

    private static void addCell(JPanel rows, JComponent component, int column, int row) {
        addCell(rows, component, column, row, 1);
    }

    private static void addCell(JPanel rows, JComponent component, int column, int row, int width) {
        GridBagConstraints cell = new GridBagConstraints();
        cell.gridx = column;
        cell.gridy = row;
        cell.gridwidth = width;
        cell.weightx = column == 1 ? 1 : 0;
        cell.fill = GridBagConstraints.HORIZONTAL;
        cell.insets = JBUI.insets(3, 0, 3, column + width == 2 ? 0 : 8);
        rows.add(component, cell);
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return fields.values().stream().findFirst().map(row -> row.path.getTextField()).orElse(null);
    }

    @Override
    protected boolean continuousValidation() {
        return false;
    }

    @Override
    protected void doOKAction() {
        Map<String, String> destinations = new LinkedHashMap<>();
        for (var entry : fields.entrySet()) {
            DestinationFields row = entry.getValue();
            String path = row.path.getText().strip();
            if (path.isEmpty()) {
                continue;
            }
            try {
                if (!HbufInsertionPaths.validate(path)) {
                    if (row.newFileName != null) {
                        HbufCodeInserter.resolveNewPath(project, path);
                    } else {
                        HbufCodeInserter.resolvePath(project, path);
                    }
                }
            } catch (IllegalArgumentException e) {
                showFieldError(e.getMessage(), row.path.getTextField());
                return;
            }
            destinations.put(entry.getKey(), path);
        }
        settings.setDestinations(destinations);
        super.doOKAction();
    }

    private void showFieldError(String message, JComponent field) {
        setErrorText(message, field);
        field.requestFocusInWindow();
    }

    private final class DestinationFields {
        private final String title;
        private final @Nullable String newFileName;
        private final TextFieldWithBrowseButton path = new TextFieldWithBrowseButton(new JBTextField(38));

        private DestinationFields(String kind, String title, @Nullable String storedPath, boolean newFile) {
            this.title = title;
            newFileName = newFile ? switch (kind) {
                case "vue_list" -> "${dataName}ListView.vue";
                case "vue_info" -> "${dataName}InfoView.vue";
                default -> "${dataName}.go";
            } : null;
            path.addActionListener(event -> browse());
            path.getTextField().setToolTipText("""
                    <html><code>${dataName}</code> is the selected data name.<br>
                    <code>${file}</code> is the Hbuf file name without .hbuf.<br>
                    <code>${fileName}</code> is the full file name.<br>
                    <code>${goPackage}</code> and <code>${tsPackage}</code> use the corresponding package declarations.<br>
                    <code>${goPackagePath}</code> uses slashes in place of dots in the package name.</html>
                    """);
            if (storedPath != null) {
                path.setText(storedPath);
            }
        }

        private void browse() {
            VirtualFile root = ProjectUtil.guessProjectDir(project);
            FileChooserDescriptor descriptor = newFileName != null
                    ? FileChooserDescriptorFactory.singleDir().withTitle("Choose Destination Folder for " + title)
                    : FileChooserDescriptorFactory.singleFile()
                            .withTitle("Choose Target File for " + title)
                            .withFileFilter(file -> !file.getFileType().isBinary());
            if (root != null) {
                descriptor.setRoots(root);
            }
            FileChooser.chooseFile(descriptor, project, path, root, file -> {
                String relativePath = root == null ? null : VfsUtilCore.getRelativePath(file, root);
                String selectedPath = relativePath == null ? file.getPath() : relativePath;
                if (newFileName == null) {
                    path.setText(selectedPath);
                } else {
                    String current = path.getText().strip().replace('\\', '/');
                    String filename = current.substring(current.lastIndexOf('/') + 1);
                    String folder = selectedPath.isEmpty() || selectedPath.endsWith("/") ? selectedPath : selectedPath + '/';
                    path.setText(folder + (filename.isEmpty() ? newFileName : filename));
                }
            });
        }
    }
}
