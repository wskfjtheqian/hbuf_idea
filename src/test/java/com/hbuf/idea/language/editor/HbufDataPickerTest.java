package com.hbuf.idea.language.editor;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBList;
import com.intellij.util.ui.UIUtil;

import javax.swing.JCheckBox;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

public class HbufDataPickerTest extends BasePlatformTestCase {
    private static final List<String> NAMES = List.of("UserInfo", "UserAudit", "AuditEntry");

    public void testFiltersByTextRegexAndInverse() {
        var picker = new HbufDataPicker(() -> {}, name -> fail("Filtering should not navigate"));
        picker.setNames(NAMES);
        var search = UIUtil.findComponentOfType(picker, SearchTextField.class);

        search.setText("audit");
        assertEquals(List.of("UserAudit", "AuditEntry"), visibleNames(picker));
        toggle(picker, "Regex");
        search.setText("^User.*Info$");
        assertEquals(List.of("UserInfo"), visibleNames(picker));
        toggle(picker, "Invert");
        assertEquals(List.of("UserAudit", "AuditEntry"), visibleNames(picker));

        search.setText("[");
        assertEmpty(visibleNames(picker));
        search.setText("^Audit");
        assertEquals(List.of("UserInfo", "UserAudit"), visibleNames(picker));
        search.setText("");
        assertEquals(NAMES, visibleNames(picker));
    }

    public void testRetainsSelectionWhileFilteredOut() {
        var changes = new AtomicInteger();
        var picker = new HbufDataPicker(changes::incrementAndGet, name -> fail("Selecting should not navigate"));
        picker.restoreSelection("UserInfo");
        picker.setNames(NAMES);
        assertEquals("UserInfo", picker.visibleSelection());
        assertEquals(0, changes.get());

        var search = UIUtil.findComponentOfType(picker, SearchTextField.class);
        search.setText("user");
        assertEquals("UserInfo", picker.visibleSelection());
        assertEquals(0, changes.get());
        search.setText("audit");
        assertEquals("UserInfo", picker.preferredSelection());
        assertNull(picker.visibleSelection());
        assertEquals(1, changes.get());

        search.setText("");
        assertEquals("UserInfo", picker.visibleSelection());
        assertEquals(2, changes.get());

        search.setText("audit");
        UIUtil.findComponentOfType(picker, JBList.class).setSelectedIndex(1);
        search.setText("");
        assertEquals("AuditEntry", picker.visibleSelection());
        picker.setNames(List.of("UserInfo", "UserAudit"));
        assertNull(picker.preferredSelection());
        assertNull(picker.visibleSelection());
    }

    private static void toggle(HbufDataPicker picker, String label) {
        UIUtil.findComponentsOfType(picker, JCheckBox.class).stream()
                .filter(box -> label.equals(box.getText()))
                .findFirst().orElseThrow().doClick(0);
    }

    private static List<?> visibleNames(HbufDataPicker picker) {
        var model = UIUtil.findComponentOfType(picker, JBList.class).getModel();
        return IntStream.range(0, model.getSize()).mapToObj(model::getElementAt).toList();
    }
}
