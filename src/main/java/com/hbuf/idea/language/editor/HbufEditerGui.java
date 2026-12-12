package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.generator.HbufCodeGenerator;
import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.ColorUtil;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.concurrency.CancellablePromise;

import javax.swing.*;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.ParagraphView;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.ViewFactory;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;


public class HbufEditerGui extends JPanel {
    private final HbufFile file;
    private final CodePreview preview = new CodePreview();
    private final HbufDataPicker dataPicker = new HbufDataPicker(this::generateCode, this::navigateToData);
    private final Map<String, JBCheckBox> operationCheckBoxes = new LinkedHashMap<>();
    private final JButton insertCodeButton = new JButton("Insert Code…");
    private HbufCodeInsertion.Generation generation;
    private CancellablePromise<PreviewResult> previewTask;
    private CompletableFuture<HbufCodeInsertion.Result> insertionTask;
    private Document sourceDocument;
    private Disposable listenersLifetime;
    private final Timer refreshTimer = new Timer(150, event -> refreshCommittedSource());
    private final DocumentListener sourceListener = new DocumentListener() {
        @Override
        public void documentChanged(@NotNull DocumentEvent event) {
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisplayable()) {
                    clearGeneration();
                    refreshTimer.restart();
                }
            }, ModalityState.nonModal());
        }
    };

    public HbufEditerGui(@Nullable HbufFile file) {
        super(new BorderLayout());
        this.file = file;
        refreshTimer.setRepeats(false);
        add(createComponent());
    }

    private JComponent createComponent() {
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
        settings.addActionListener(event -> HbufInsertionSettingsWindow.open(file.getProject()));
        options.add(settings);
        insertCodeButton.setEnabled(false);
        insertCodeButton.addActionListener(event -> insertGeneratedCode());
        options.add(insertCodeButton);

        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.add(options, BorderLayout.NORTH);
        rightPanel.add(new JBScrollPane(preview), BorderLayout.CENTER);

        OnePixelSplitter leftSplitter = new OnePixelSplitter(false, 0.3f);
        leftSplitter.setFirstComponent(dataPicker);
        leftSplitter.setSecondComponent(rightPanel);
        return leftSplitter;
    }

    private void addOperationCheckBox(JPanel options, String operation, String label) {
        JBCheckBox checkBox = new JBCheckBox(label, true);
        checkBox.addItemListener(event -> generateCode());
        operationCheckBoxes.put(operation, checkBox);
        options.add(checkBox);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        if (file != null) {
            Project project = file.getProject();
            sourceDocument = ReadAction.computeBlocking(() -> PsiDocumentManager.getInstance(project).getDocument(file));
            listenersLifetime = Disposer.newDisposable();
            Disposer.register(project, listenersLifetime);
            if (sourceDocument != null) {
                sourceDocument.addDocumentListener(sourceListener, listenersLifetime);
            }
            project.getMessageBus().connect(listenersLifetime).subscribe(HbufInsertionSettings.TEMPLATES_CHANGED,
                    () -> ApplicationManager.getApplication().invokeLater(() -> {
                        if (isDisplayable()) {
                            generateCode();
                        }
                    }, ModalityState.nonModal()));
            refreshCommittedSource();
        }
    }

    @Override
    public void removeNotify() {
        refreshTimer.stop();
        clearGeneration();
        if (listenersLifetime != null) {
            Disposer.dispose(listenersLifetime);
            listenersLifetime = null;
        }
        sourceDocument = null;
        if (insertionTask != null) {
            insertionTask.cancel(false);
            insertionTask = null;
        }
        super.removeNotify();
    }

    private void refreshCommittedSource() {
        if (!isDisplayable() || file == null || file.getProject().isDisposed()) {
            return;
        }
        if (sourceDocument == null) {
            refreshDataList();
            return;
        }
        PsiDocumentManager.getInstance(file.getProject()).performForCommittedDocument(sourceDocument, () -> {
            if (isDisplayable()) {
                refreshDataList();
            }
        });
    }

    @Nullable String getSelectedDataName() {
        return dataPicker.preferredSelection();
    }

    void restoreSelectedDataName(@Nullable String name) {
        dataPicker.restoreSelection(name);
        if (isDisplayable()) {
            generateCode();
        }
    }

    private void refreshDataList() {
        var names = ReadAction.computeBlocking(() -> PsiTreeUtil.findChildrenOfAnyType(file, HbufDataElement.class)
                .stream().map(HbufDataElement::getName).filter(Objects::nonNull).toList());
        dataPicker.setNames(names);
        generateCode();
    }

    private void navigateToData(String name) {
        if (file == null || file.getProject().isDisposed()) {
            return;
        }
        var project = file.getProject();
        Runnable navigate = () -> {
            var descriptor = ReadAction.computeBlocking(() -> {
                var virtualFile = file.getVirtualFile();
                if (project.isDisposed() || !file.isValid() || virtualFile == null || !virtualFile.isValid()) {
                    return null;
                }
                return PsiTreeUtil.findChildrenOfAnyType(file, HbufDataElement.class).stream()
                        .filter(data -> name.equals(data.getName()))
                        .findFirst()
                        .map(data -> new OpenFileDescriptor(project, virtualFile, data.getIdentName().getTextOffset())
                                .setUseCurrentWindow(true))
                        .orElse(null);
            });
            if (descriptor != null) {
                descriptor.navigate(true);
            }
        };
        if (sourceDocument == null) {
            navigate.run();
        } else {
            PsiDocumentManager.getInstance(project).performForCommittedDocument(sourceDocument, navigate);
        }
    }

    private void clearGeneration() {
        if (previewTask != null) {
            previewTask.cancel();
            previewTask = null;
        }
        generation = null;
        insertCodeButton.setEnabled(false);
    }

    public void generateCode() {
        clearGeneration();
        String selectedName = dataPicker.visibleSelection();
        if (file == null || selectedName == null) {
            preview.showDocument(new DefaultStyledDocument(), List.of());
            return;
        }

        List<String> operations = new ArrayList<>();
        operationCheckBoxes.forEach((operation, checkBox) -> {
            if (checkBox.isSelected()) {
                operations.add(operation);
            }
        });

        var project = file.getProject();
        var scheme = EditorColorsManager.getInstance().getGlobalScheme();
        int headingSize = preview.getFont().getSize() + 2;
        previewTask = ReadAction.nonBlocking(() -> {
                    try {
                        var generated = HbufCodeInsertion.generate(file, selectedName, null, operations);
                        return new PreviewResult(generated, renderPreview(generated.artifacts(), scheme, project, headingSize), null);
                    } catch (IllegalArgumentException error) {
                        return new PreviewResult(null, null, error.getMessage());
                    }
                }).withDocumentsCommitted(project)
                .expireWith(project)
                .finishOnUiThread(ModalityState.nonModal(), result -> {
                    if (!isDisplayable()) {
                        return;
                    }
                    if (result.rendered() != null) {
                        preview.setForeground(scheme.getDefaultForeground());
                        preview.setBackground(scheme.getDefaultBackground());
                        preview.showDocument(result.rendered().document(), result.rendered().blocks());
                        generation = result.generation();
                        insertCodeButton.setEnabled(insertionTask == null && generation != null && !generation.artifacts().isEmpty());
                    } else {
                        preview.showDocument(new DefaultStyledDocument(), List.of());
                        preview.setText(result.error());
                    }
                }).submit(AppExecutorUtil.getAppExecutorService());
    }

    private void insertGeneratedCode() {
        if (file == null || generation == null || generation.artifacts().isEmpty() || insertionTask != null) {
            return;
        }
        String selectedName = dataPicker.visibleSelection();
        insertCodeButton.setEnabled(false);
        var task = HbufCodeInsertion.confirmAndInsert(generation, this, () -> true);
        insertionTask = task;
        task.whenComplete((result, failure) -> ApplicationManager.getApplication().invokeLater(() -> {
            if (insertionTask != task || !isDisplayable()) {
                return;
            }
            insertionTask = null;
            insertCodeButton.setEnabled(generation != null && !generation.artifacts().isEmpty());
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
                Messages.showErrorDialog(this, cause.getMessage(), "Insert Code");
            } else if (result.status() == HbufCodeInsertion.Status.NO_TARGETS) {
                Messages.showInfoMessage(this, "Set a target file in Operations Settings for the code you want to insert.",
                        "Insert Code");
            } else if (result.status() == HbufCodeInsertion.Status.INSERTED) {
                var statusBar = WindowManager.getInstance().getStatusBar(file.getProject());
                if (statusBar != null) {
                    statusBar.setInfo("Inserted generated code for " + selectedName);
                }
            }
        }, ModalityState.nonModal()));
    }

    private static RenderedPreview renderPreview(List<HbufCodeGenerator.Artifact> artifacts, EditorColorsScheme scheme,
                                                 Project project, int headingSize) {
        SimpleAttributeSet headingStyle = new SimpleAttributeSet();
        StyleConstants.setBold(headingStyle, true);
        StyleConstants.setFontSize(headingStyle, headingSize);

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
                PreviewSyntaxHighlighter.highlight(document, offset, source, artifact.language(), scheme, project);
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException("Could not render the generated code preview", e);
        }
        return new RenderedPreview(document, blocks);
    }

    private record PreviewResult(@Nullable HbufCodeInsertion.Generation generation, @Nullable RenderedPreview rendered,
                                 @Nullable String error) {
    }

    private record RenderedPreview(DefaultStyledDocument document, List<CodeBlock> blocks) {
    }

    private record CodeBlock(int start, int lastCharacter) {
    }

    private static final class NoWrapEditorKit extends StyledEditorKit {
        @Override
        public ViewFactory getViewFactory() {
            ViewFactory styledViews = super.getViewFactory();
            return element -> AbstractDocument.ParagraphElementName.equals(element.getName())
                    ? new ParagraphView(element) {
                        @Override
                        public int getFlowSpan(int rowIndex) {
                            return Integer.MAX_VALUE;
                        }
                    }
                    : styledViews.create(element);
        }
    }

    private static final class CodePreview extends JTextPane {
        private List<CodeBlock> blocks = List.of();

        private CodePreview() {
            setEditorKit(new NoWrapEditorKit());
            setEditable(false);
            setOpaque(false);
            setBorder(JBUI.Borders.empty(16, 24));
        }

        @Override
        public Dimension getPreferredSize() {
            return getUI().getPreferredSize(this);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return getParent() instanceof JViewport viewport
                    && getPreferredSize().width <= viewport.getExtentSize().width;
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
