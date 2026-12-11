package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.ColorUtil;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.ListSelectionEvent;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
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
    private final Map<String, CollapsibleCheckBoxPanel> operationPanels = new LinkedHashMap<>();

    DefaultListModel<String> listModel = new DefaultListModel<>();
    private String listSelected;

    private JList<String> dataList;

    public HbufEditerGui(@Nullable HbufFile file) {
        this.file = file;
        add(createComponent());
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
    }

    public JComponent createComponent() {
        dataList = new JBList<>(listModel);
        JBScrollPane leftPanel = new JBScrollPane(dataList);

        CollapsibleCheckBoxGroup group = new CollapsibleCheckBoxGroup(true);
        addOperationPanel(group, "list", "List");
        addOperationPanel(group, "export", "Export");
        addOperationPanel(group, "add", "Add");
        addOperationPanel(group, "get", "Get");
        addOperationPanel(group, "set", "Set");
        addOperationPanel(group, "del", "Del");
        addOperationPanel(group, "status", "Status");

        OnePixelSplitter rightSplitter = new OnePixelSplitter(false, 0.3f);
        rightSplitter.setFirstComponent(group);
        rightSplitter.setSecondComponent(new JBScrollPane(preview));

        OnePixelSplitter leftSplitter = new OnePixelSplitter(false, 0.3f);
        leftSplitter.setFirstComponent(leftPanel);
        leftSplitter.setSecondComponent(rightSplitter);

        dataList.addListSelectionListener(this::onListSelection);
        return leftSplitter;
    }

    private void addOperationPanel(CollapsibleCheckBoxGroup group, String operation, String label) {
        CollapsibleCheckBoxPanel panel = new CollapsibleCheckBoxPanel(label, new JBLabel(""), true);
        panel.getCheckBox().addChangeListener(event -> generateCode());
        operationPanels.put(operation, panel);
        group.addPanel(panel);
    }

    private void onListSelection(ListSelectionEvent e) {
        if (!e.getValueIsAdjusting()) {
            this.listSelected = dataList.getSelectedValue();
            if (listSelected != null) {
                this.generateCode();
            }
        }
    }

    private void setDataList() {
        @NotNull Collection<HbufDataElement> dataElements = PsiTreeUtil.findChildrenOfAnyType(file, HbufDataElement.class);

        for (HbufDataElement element : dataElements) {
            listModel.addElement(element.getName());
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        listModel.clear();
        setDataList();
    }


    public void generateCode() {
        if (file == null || listSelected == null) {
            return;
        }

        List<String> operations = new ArrayList<>();
        operationPanels.forEach((operation, panel) -> {
            if (panel.getCheckBox().isSelected()) {
                operations.add(operation);
            }
        });

        try {
            List<HbufCodeGenerator.Artifact> artifacts = ReadAction.compute(
                    () -> HbufCodeGenerator.generate(file, listSelected, null, operations));
            showPreview(artifacts);
        } catch (IllegalArgumentException e) {
            preview.showDocument(new DefaultStyledDocument(), List.of());
            preview.setText(e.getMessage());
        }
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
