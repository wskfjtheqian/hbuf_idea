package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.List;

public class HbufCodeInsertionTest extends BasePlatformTestCase {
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
