package com.hbuf.idea.language.editor;

import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.xmlb.XmlSerializer;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class HbufInsertionSettingsTest extends BasePlatformTestCase {
    public void testInsertionPathsStayAtTopWhenEnlarged() {
        var window = new HbufInsertionSettingsWindow(getProject());
        try {
            var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(
                    JScrollPane.class, window.getPreferredFocusedComponent());
            var form = (JComponent) scroll.getViewport().getView();
            var heading = UIUtil.findComponentsOfType(form, JLabel.class).stream()
                    .filter(label -> "New Files".equals(label.getText()))
                    .findFirst().orElseThrow();
            var preferred = form.getPreferredSize();

            form.setSize(preferred);
            form.doLayout();
            heading.getParent().doLayout();
            int initialY = SwingUtilities.convertPoint(heading, 0, 0, form).y;

            form.setSize(preferred.width + 240, preferred.height + 240);
            form.doLayout();
            heading.getParent().doLayout();
            assertEquals(initialY, SwingUtilities.convertPoint(heading, 0, 0, form).y);
        } finally {
            window.close();
        }
    }

    public void testReadsLegacyDestinations() throws Exception {
        var element = JDOMUtil.load("""
                <component name="HbufCodeInsertionSettings">
                  <option name="destinations">
                    <list>
                      <StoredDestination>
                        <option name="kind" value="go_server" />
                        <option name="path" value="server/${dataName}.go" />
                      </StoredDestination>
                    </list>
                  </option>
                </component>
                """);
        var settings = new HbufInsertionSettings(getProject());
        settings.loadState(XmlSerializer.deserialize(element, HbufInsertionSettings.SettingsState.class));
        assertEquals(Map.of("go_server", "server/${dataName}.go"), settings.getDestinations());
        assertTrue(settings.getTemplates().isEmpty());
    }

    public void testRoundTripsTemplateTextVerbatim() throws Exception {
        var settings = new HbufInsertionSettings(getProject());
        var destinations = Map.of("sql", "migrations/schema.sql");
        String template = "\n\t#if ($genAdd)\nSELECT '<中文 & 😀> $PROJECT_DIR$'; \r\n#end\n\n";
        var templates = Map.of("sql", template, "go_server", "", "hbuf_server", "\t// 纯文本 & <模板>\n");
        settings.setConfiguration(destinations, templates);

        String xml = JDOMUtil.writeElement(XmlSerializer.serialize(settings.getState()));
        var restored = new HbufInsertionSettings(getProject());
        restored.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), HbufInsertionSettings.SettingsState.class));
        assertEquals(destinations, restored.getDestinations());
        assertEquals(templates, restored.getTemplates());
    }

    public void testPublishesTemplateChangesForTheProject() {
        var changes = new AtomicInteger();
        getProject().getMessageBus().connect(getTestRootDisposable())
                .subscribe(HbufInsertionSettings.TEMPLATES_CHANGED, changes::incrementAndGet);
        var settings = new HbufInsertionSettings(getProject());
        var destinations = Map.of("sql", "migrations/schema.sql");
        var templates = Map.of("sql", "CREATE TABLE $sqlTable");

        settings.setConfiguration(destinations, Map.of());
        assertEquals(0, changes.get());
        settings.setConfiguration(destinations, templates);
        assertEquals(1, changes.get());
        settings.setConfiguration(Map.of(), templates);
        assertEquals(1, changes.get());
        settings.setConfiguration(Map.of(), Map.of());
        assertEquals(2, changes.get());
    }
}
