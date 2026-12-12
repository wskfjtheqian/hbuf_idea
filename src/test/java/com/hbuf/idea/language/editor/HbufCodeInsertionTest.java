package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.List;
import java.util.Map;

public class HbufCodeInsertionTest extends BasePlatformTestCase {
    @Override
    protected void tearDown() throws Exception {
        try {
            HbufInsertionSettings.getInstance(getProject()).setConfiguration(Map.of(), Map.of());
        } finally {
            super.tearDown();
        }
    }

    public void testProjectTemplateIsReusedAndChangesInvalidateReview() {
        var source = (HbufFile) myFixture.configureByText("generated.hbuf", """
                data CustomItem {
                    [db:key="true"] int64 id = 1
                }
                """);
        var settings = HbufInsertionSettings.getInstance(getProject());
        settings.setConfiguration(Map.of(), Map.of("sql", "-- $dataName\ncreate table $sqlTable(id BIGINT);\n"));
        var generation = ReadAction.compute(() -> HbufCodeInsertion.generate(source, "CustomItem", List.of("sql"), List.of()));
        assertEquals("-- CustomItem\ncreate table custom_item(id BIGINT);\n", generation.artifacts().get(0).content());
        ReadAction.run(generation::checkSource);

        settings.setConfiguration(Map.of(), Map.of());
        var error = org.junit.Assert.assertThrows(IllegalArgumentException.class,
                () -> ReadAction.run(generation::checkSource));
        assertTrue(error.getMessage(), error.getMessage().contains("Project templates changed"));
        var regenerated = ReadAction.compute(() -> HbufCodeInsertion.generate(source, "CustomItem", List.of("sql"), List.of()));
        assertTrue(regenerated.artifacts().get(0).content().contains("primary key (id)"));
    }

    public void testInvalidTemplateNamesItsOutput() {
        var source = (HbufFile) myFixture.configureByText("generated.hbuf", "data Item {}\n");
        HbufInsertionSettings.getInstance(getProject()).setConfiguration(Map.of(), Map.of("sql", "#if($dataName)"));
        var error = org.junit.Assert.assertThrows(IllegalArgumentException.class,
                () -> ReadAction.compute(() -> HbufCodeInsertion.generate(source, "Item", List.of("sql"), List.of())));
        assertTrue(error.getMessage(), error.getMessage().contains("Custom template for Create Table SQL Code"));
    }

    public void testGenerationRejectsEditedSourceEvenBeforePsiCommit() {
        var source = (HbufFile) myFixture.configureByText("review.hbuf", """
                data Item {
                    [db:key="true"] int64 id = 1
                    [db:] string previous_name = 2
                }
                """);
        var generation = ReadAction.compute(() -> HbufCodeInsertion.generate(source, "Item", List.of("sql"), List.of()));
        ReadAction.run(generation::checkSource);

        var document = myFixture.getEditor().getDocument();
        int offset = document.getText().indexOf("previous_name");
        WriteCommandAction.runWriteCommandAction(getProject(), () ->
                document.replaceString(offset, offset + "previous_name".length(), "updated_name"));

        var error = org.junit.Assert.assertThrows(IllegalArgumentException.class,
                () -> ReadAction.run(generation::checkSource));
        assertTrue(error.getMessage().contains("Hbuf source changed"));
    }
}
