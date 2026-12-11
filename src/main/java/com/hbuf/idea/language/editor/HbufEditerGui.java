package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.util.PsiTreeUtil;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


public class HbufEditerGui extends JPanel {
    private final HbufFile file;
    private final JTextPane preview = new JTextPane();
    private final Map<String, CollapsibleCheckBoxPanel> operationPanels = new LinkedHashMap<>();

    DefaultListModel<String> listModel = new DefaultListModel<>();
    private String listSelected;

    private JList<String> dataList;

    public HbufEditerGui(@Nullable HbufFile file) {
        this.file = file;
        preview.setEditable(false);
        preview.setBorder(JBUI.Borders.empty(8, 12));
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
            preview.setDocument(new DefaultStyledDocument());
            preview.setText(e.getMessage());
        }
    }

    private void showPreview(List<HbufCodeGenerator.Artifact> artifacts) {
        SimpleAttributeSet headingStyle = new SimpleAttributeSet();
        StyleConstants.setBold(headingStyle, true);
        StyleConstants.setFontSize(headingStyle, preview.getFont().getSize() + 2);

        SimpleAttributeSet codeStyle = new SimpleAttributeSet();
        StyleConstants.setFontFamily(codeStyle, Font.MONOSPACED);

        DefaultStyledDocument document = new DefaultStyledDocument();
        try {
            for (HbufCodeGenerator.Artifact artifact : artifacts) {
                document.insertString(document.getLength(), artifact.title() + "\n", headingStyle);
                String separator = artifact.content().endsWith("\n") ? "\n" : "\n\n";
                document.insertString(document.getLength(), artifact.content() + separator, codeStyle);
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException("Could not render the generated code preview", e);
        }
        preview.setDocument(document);
        preview.setCaretPosition(0);
    }
}
