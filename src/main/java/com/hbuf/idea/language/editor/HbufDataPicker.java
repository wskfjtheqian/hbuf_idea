package com.hbuf.idea.language.editor;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonShortcuts;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.WrapLayout;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

final class HbufDataPicker extends JPanel {
    private final SearchTextField search = new SearchTextField(false);
    private final JBCheckBox regex = new JBCheckBox("Regex");
    private final JBCheckBox invert = new JBCheckBox("Invert");
    private final DefaultListModel<String> model = new DefaultListModel<>();
    private final JBList<String> list = new JBList<>(model);
    private final Runnable selectionChanged;
    private List<String> names = List.of();
    private @Nullable String preferredSelection;
    private @Nullable String visibleSelection;
    private boolean updatingList;

    HbufDataPicker(Runnable selectionChanged, Consumer<String> navigateToSource) {
        super(new BorderLayout(0, JBUI.scale(4)));
        this.selectionChanged = selectionChanged;
        setBorder(JBUI.Borders.empty(8));

        search.getTextEditor().getEmptyText().setText("Search Data");
        search.getTextEditor().getAccessibleContext().setAccessibleName("Search Data");
        regex.setToolTipText("Match Data names using a regular expression");
        invert.setToolTipText("Show Data names that do not match the search");
        JPanel options = new JPanel(new WrapLayout(FlowLayout.LEADING, JBUI.scale(4), JBUI.scale(2)));
        options.add(regex);
        options.add(invert);
        JPanel filters = new JPanel(new BorderLayout());
        filters.add(search, BorderLayout.CENTER);
        filters.add(options, BorderLayout.SOUTH);
        add(filters, BorderLayout.NORTH);

        list.getAccessibleContext().setAccessibleName("Data declarations");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBorder(JBUI.Borders.empty(4));
        list.setCellRenderer(new SimpleListCellRenderer<>() {
            @Override
            public void customize(@NotNull JList<? extends String> list, String name, int index,
                                  boolean selected, boolean focused) {
                setText(name);
                setBorder(JBUI.Borders.empty(4, 8));
            }
        });
        add(new JBScrollPane(list), BorderLayout.CENTER);
        installSourceNavigation(navigateToSource);

        search.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent event) {
                updateList(true);
            }
        });
        regex.addItemListener(event -> updateList(true));
        invert.addItemListener(event -> updateList(true));
        list.addListSelectionListener(event -> {
            if (updatingList || event.getValueIsAdjusting()) {
                return;
            }
            String selectedName = list.getSelectedValue();
            if (!Objects.equals(visibleSelection, selectedName)) {
                preferredSelection = selectedName;
                visibleSelection = selectedName;
                selectionChanged.run();
            }
        });
        updateList(false);
    }

    private void installSourceNavigation(Consumer<String> navigateToSource) {
        new DoubleClickListener() {
            @Override
            protected boolean onDoubleClick(@NotNull MouseEvent event) {
                int index = list.locationToIndex(event.getPoint());
                var bounds = index < 0 ? null : list.getCellBounds(index, index);
                if (!SwingUtilities.isLeftMouseButton(event) || bounds == null || !bounds.contains(event.getPoint())) {
                    return false;
                }
                navigateToSource.accept(model.get(index));
                return true;
            }
        }.installOn(list);

        var action = new DumbAwareAction("Go to Source", null, AllIcons.Actions.EditSource) {
            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }

            @Override
            public void update(@NotNull AnActionEvent event) {
                event.getPresentation().setEnabled(list.getSelectedIndex() >= 0);
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent event) {
                String name = list.getSelectedValue();
                if (name != null) {
                    navigateToSource.accept(name);
                }
            }
        };
        action.registerCustomShortcutSet(CommonShortcuts.getEditSource(), list);
        PopupHandler.installSelectionListPopup(list, new DefaultActionGroup(action), "Hbuf.DataPicker");
    }

    void setNames(List<String> names) {
        this.names = List.copyOf(names);
        if (preferredSelection != null && !this.names.contains(preferredSelection)) {
            preferredSelection = null;
        }
        updateList(false);
    }

    void restoreSelection(@Nullable String name) {
        preferredSelection = name;
        updateList(false);
    }

    @Nullable String preferredSelection() {
        return preferredSelection;
    }

    @Nullable String visibleSelection() {
        return visibleSelection;
    }

    private void updateList(boolean notify) {
        List<String> matches = matchingNames();
        updatingList = true;
        try {
            model.clear();
            model.addAll(matches);
            list.setSelectedValue(preferredSelection, !Objects.equals(preferredSelection, visibleSelection));
        } finally {
            updatingList = false;
        }
        updateVisibleSelection(notify);
    }

    private List<String> matchingNames() {
        String query = search.getText();
        var editor = search.getTextEditor();
        editor.putClientProperty("JComponent.outline", null);
        editor.setToolTipText(null);
        editor.getAccessibleContext().setAccessibleDescription(null);
        list.setEmptyText(query.isEmpty() ? "No Data declarations" : "No matching Data");
        if (query.isEmpty()) {
            return names;
        }

        Predicate<String> matches;
        try {
            matches = regex.isSelected() ? Pattern.compile(query).asPredicate() : name -> StringUtil.containsIgnoreCase(name, query);
        } catch (PatternSyntaxException error) {
            editor.putClientProperty("JComponent.outline", "error");
            editor.setToolTipText(error.getDescription());
            editor.getAccessibleContext().setAccessibleDescription("Invalid regular expression. " + error.getDescription());
            list.getEmptyText().setText("Invalid regular expression", SimpleTextAttributes.ERROR_ATTRIBUTES);
            return List.of();
        }
        return names.stream().filter(invert.isSelected() ? matches.negate() : matches).toList();
    }

    private void updateVisibleSelection(boolean notify) {
        String selectedName = list.getSelectedValue();
        boolean changed = !Objects.equals(visibleSelection, selectedName);
        visibleSelection = selectedName;
        if (notify && changed) {
            selectionChanged.run();
        }
    }
}
