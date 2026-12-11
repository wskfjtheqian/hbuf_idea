package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.ColorUtil;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.ListSelectionEvent;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


public class HbufEditerGui extends JPanel {
    private final HbufFile file;
    private final CodePreview preview = new CodePreview();
    private final Map<String, JBCheckBox> operationCheckBoxes = new LinkedHashMap<>();
    private final JButton insertCodeButton = new JButton("Insert Code…");
    private List<HbufCodeGenerator.Artifact> generatedArtifacts = List.of();

    DefaultListModel<String> listModel = new DefaultListModel<>();
    private String listSelected;
    private boolean refreshingDataList;

    private JList<String> dataList;

    public HbufEditerGui(@Nullable HbufFile file) {
        super(new BorderLayout());
        this.file = file;
        add(createComponent());
    }

    private JComponent createComponent() {
        dataList = new JBList<>(listModel);
        dataList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JBScrollPane leftPanel = new JBScrollPane(dataList);

        JPanel options = new JPanel(new WrapLayout(FlowLayout.LEADING, JBUI.scale(6), JBUI.scale(3)));
        options.setBorder(JBUI.Borders.empty(5, 4));
        options.add(new JBLabel("Operations"));
        addOperationCheckBox(options, "list", "List");
        addOperationCheckBox(options, "export", "Export");
        addOperationCheckBox(options, "add", "Add");
        addOperationCheckBox(options, "get", "Get");
        addOperationCheckBox(options, "set", "Set");
        addOperationCheckBox(options, "del", "Del");
        addOperationCheckBox(options, "status", "Status");
        JButton settings = new JButton("Settings…");
        settings.setEnabled(file != null);
        settings.addActionListener(event -> new HbufInsertionSettingsDialog(file.getProject(), this).showAndGet());
        options.add(settings);
        insertCodeButton.setEnabled(false);
        insertCodeButton.addActionListener(event -> insertGeneratedCode());
        options.add(insertCodeButton);

        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.add(options, BorderLayout.NORTH);
        rightPanel.add(new JBScrollPane(preview), BorderLayout.CENTER);

        OnePixelSplitter leftSplitter = new OnePixelSplitter(false, 0.3f);
        leftSplitter.setFirstComponent(leftPanel);
        leftSplitter.setSecondComponent(rightPanel);

        dataList.addListSelectionListener(this::onListSelection);
        return leftSplitter;
    }

    private void addOperationCheckBox(JPanel options, String operation, String label) {
        JBCheckBox checkBox = new JBCheckBox(label, true);
        checkBox.addItemListener(event -> generateCode());
        operationCheckBoxes.put(operation, checkBox);
        options.add(checkBox);
    }

    private void onListSelection(ListSelectionEvent e) {
        if (!refreshingDataList && !e.getValueIsAdjusting()) {
            this.listSelected = dataList.getSelectedValue();
            this.generateCode();
        }
    }

    private void setDataList() {
        if (file == null) {
            return;
        }
        @NotNull Collection<HbufDataElement> dataElements = PsiTreeUtil.findChildrenOfAnyType(file, HbufDataElement.class);

        for (HbufDataElement element : dataElements) {
            listModel.addElement(element.getName());
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        refreshDataList(listSelected);
    }

    @Nullable String getSelectedDataName() {
        return listSelected;
    }

    void restoreSelectedDataName(@Nullable String name) {
        listSelected = name;
        if (isDisplayable()) {
            refreshDataList(name);
        }
    }

    private void refreshDataList(@Nullable String name) {
        refreshingDataList = true;
        try {
            listModel.clear();
            setDataList();
            dataList.setSelectedValue(name, false);
        } finally {
            refreshingDataList = false;
        }
        listSelected = dataList.getSelectedValue();
        generateCode();
    }

    public void generateCode() {
        generatedArtifacts = List.of();
        insertCodeButton.setEnabled(false);
        if (file == null || listSelected == null) {
            preview.showDocument(new DefaultStyledDocument(), List.of());
            return;
        }

        List<String> operations = new ArrayList<>();
        operationCheckBoxes.forEach((operation, checkBox) -> {
            if (checkBox.isSelected()) {
                operations.add(operation);
            }
        });

        try {
            List<HbufCodeGenerator.Artifact> artifacts = ReadAction.compute(
                    () -> HbufCodeGenerator.generate(file, listSelected, null, operations));
            showPreview(artifacts);
            generatedArtifacts = artifacts;
            insertCodeButton.setEnabled(!artifacts.isEmpty());
        } catch (IllegalArgumentException e) {
            preview.showDocument(new DefaultStyledDocument(), List.of());
            preview.setText(e.getMessage());
        }
    }

    private void insertGeneratedCode() {
        if (file == null || listSelected == null || generatedArtifacts.isEmpty()) {
            return;
        }

        var project = file.getProject();
        try {
            var destinations = HbufInsertionSettings.getInstance(project).getDestinations();
            var plan = HbufCodeInserter.plan(file, listSelected, generatedArtifacts, destinations);
            if (plan.isEmpty()) {
                Messages.showInfoMessage(this,
                        "Set a target file in Operations Settings for the code you want to insert.", "Insert Code");
                return;
            }
            if (confirmInsertion(plan)) {
                HbufCodeInserter.insert(project, plan);
                var statusBar = WindowManager.getInstance().getStatusBar(project);
                if (statusBar != null) {
                    statusBar.setInfo("Inserted generated code for " + listSelected);
                }
            }
        } catch (IllegalArgumentException e) {
            Messages.showErrorDialog(this, e.getMessage(), "Insert Code");
        }
    }

    private boolean confirmInsertion(List<HbufCodeInserter.Insertion> plan) {
        var summary = new StringBuilder();
        for (var insertion : plan) {
            var mergeKind = HbufCodeInserter.mergeKind(insertion.artifact().kind());
            String position = mergeKind != null ? mergeKind.summary : "Append at end of file";
            if (!summary.isEmpty()) {
                summary.append("\n\n");
            }
            summary.append(insertion.artifact().title()).append('\n').append(insertion.path());
            if (insertion.hasChanges()) {
                if (insertion.createsFile()) {
                    summary.append(" · Create new file");
                } else {
                    summary.append(" · ").append(position).append(" (line ").append(insertion.line()).append(')');
                }
            } else {
                summary.append(" · No changes");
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

        boolean hasChanges = plan.stream().anyMatch(HbufCodeInserter.Insertion::hasChanges);
        return new DialogWrapper(this, true) {
            {
                if (hasChanges) {
                    setTitle("Insert Generated Code for " + listSelected);
                    setOKButtonText("Insert Code");
                } else {
                    setTitle("No New Code for " + listSelected);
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

    private void showPreview(List<HbufCodeGenerator.Artifact> artifacts) {
        var scheme = EditorColorsManager.getInstance().getGlobalScheme();
        var project = file == null ? null : file.getProject();
        SimpleAttributeSet headingStyle = new SimpleAttributeSet();
        StyleConstants.setBold(headingStyle, true);
        StyleConstants.setFontSize(headingStyle, preview.getFont().getSize() + 2);

        SimpleAttributeSet codeStyle = new SimpleAttributeSet();
        StyleConstants.setFontFamily(codeStyle, Font.MONOSPACED);

        SimpleAttributeSet headingSpacing = new SimpleAttributeSet();
        StyleConstants.setSpaceBelow(headingSpacing, JBUI.scale(18));
        SimpleAttributeSet nextHeadingSpacing = new SimpleAttributeSet(headingSpacing);
        StyleConstants.setSpaceAbove(nextHeadingSpacing, JBUI.scale(14));
        SimpleAttributeSet codeIndent = new SimpleAttributeSet();
        StyleConstants.setLeftIndent(codeIndent, JBUI.scale(16));
        StyleConstants.setRightIndent(codeIndent, JBUI.scale(16));

        DefaultStyledDocument document = new DefaultStyledDocument();
        List<CodeBlock> blocks = new ArrayList<>();
        try {
            for (HbufCodeGenerator.Artifact artifact : artifacts) {
                int headingOffset = document.getLength();
                document.insertString(headingOffset, artifact.title() + "\n", headingStyle);
                int offset = document.getLength();
                String source = artifact.content();
                String separator = source.endsWith("\n") ? "\n" : "\n\n";
                document.insertString(offset, source + separator, codeStyle);
                document.setParagraphAttributes(headingOffset, 0,
                        headingOffset == 0 ? headingSpacing : nextHeadingSpacing, false);
                if (!source.isEmpty()) {
                    document.setParagraphAttributes(offset, source.length(), codeIndent, false);
                    blocks.add(new CodeBlock(offset, offset + source.length() - 1));
                }
                ReadAction.run(() -> PreviewSyntaxHighlighter.highlight(
                        document, offset, source, artifact.language(), scheme, project));
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException("Could not render the generated code preview", e);
        }
        preview.setForeground(scheme.getDefaultForeground());
        preview.setBackground(scheme.getDefaultBackground());
        preview.showDocument(document, blocks);
    }

    private record CodeBlock(int start, int lastCharacter) {
    }

    private static final class CodePreview extends JTextPane {
        private List<CodeBlock> blocks = List.of();

        private CodePreview() {
            setEditable(false);
            setOpaque(false);
            setBorder(JBUI.Borders.empty(16, 24));
        }

        private void showDocument(DefaultStyledDocument document, List<CodeBlock> blocks) {
            this.blocks = List.copyOf(blocks);
            setDocument(document);
            setCaretPosition(0);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D background = (Graphics2D) graphics.create();
            try {
                background.setColor(getBackground());
                background.fillRect(0, 0, getWidth(), getHeight());
                background.setColor(ColorUtil.mix(getBackground(), getForeground(), 0.10));
                background.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                var insets = getInsets();
                int width = getWidth() - insets.left - insets.right;
                int padding = JBUI.scale(10);
                int radius = JBUI.scale(8);
                for (CodeBlock block : blocks) {
                    var firstLine = modelToView2D(block.start());
                    var lastLine = modelToView2D(block.lastCharacter());
                    if (firstLine != null && lastLine != null) {
                        int top = (int) Math.floor(firstLine.getY()) - padding;
                        int bottom = (int) Math.ceil(lastLine.getMaxY()) + padding;
                        background.fillRoundRect(insets.left, top, width, bottom - top, radius, radius);
                    }
                }
            } catch (BadLocationException e) {
                throw new IllegalStateException("Could not locate the generated code block", e);
            } finally {
                background.dispose();
            }
            super.paintComponent(graphics);
        }
    }
}
