package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.TextEditorWithPreview;
import com.intellij.openapi.project.Project;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import org.intellij.plugins.markdown.lang.MarkdownFileType;
import org.intellij.plugins.markdown.ui.preview.MarkdownEditorWithPreview;
import org.intellij.plugins.markdown.ui.preview.MarkdownSplitEditorProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.ListSelectionEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


public class HbufEditerGui extends JPanel {
    private final HbufFile file;
    private final Project project;
    private final Map<String, CollapsibleCheckBoxPanel> operationPanels = new LinkedHashMap<>();

    DefaultListModel<String> listModel = new DefaultListModel<>();
    private LightVirtualFile vFile;
    private String listSelected;

    private JList<String> dataList;
    private MarkdownEditorWithPreview mdEditor;

    public HbufEditerGui(@Nullable HbufFile file, Project project) {
        this.file = file;
        this.project = project;
        add(createComponent());
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));

    }

    public JComponent createComponent() {
        dataList = new JBList<>(listModel);
        JBScrollPane leftPanel = new JBScrollPane(dataList);

        this.vFile = new LightVirtualFile("temp.md", MarkdownFileType.INSTANCE, "");
        vFile.setWritable(true);

        MarkdownSplitEditorProvider provider = new MarkdownSplitEditorProvider();
        mdEditor = (MarkdownEditorWithPreview) provider.createEditor(project, vFile);
        mdEditor.setLayout(TextEditorWithPreview.Layout.SHOW_PREVIEW);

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
        rightSplitter.setSecondComponent(mdEditor.getComponent());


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


    public void dispose() {
        this.mdEditor.dispose();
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

        StringBuilder code = new StringBuilder();
        try {
            List<HbufCodeGenerator.Artifact> artifacts = ReadAction.compute(
                    () -> HbufCodeGenerator.generate(file, listSelected, null, operations));
            for (HbufCodeGenerator.Artifact artifact : artifacts) {
                code.append("### ").append(artifact.title()).append("\n")
                        .append("```").append(artifact.language()).append("\n")
                        .append(artifact.content())
                        .append("```\n\n");
            }
        } catch (IllegalArgumentException e) {
            code.append(e.getMessage());
        }

        ApplicationManager.getApplication().runWriteAction(
                () -> mdEditor.getEditor().getDocument().setText(code.toString()));
    }
}
