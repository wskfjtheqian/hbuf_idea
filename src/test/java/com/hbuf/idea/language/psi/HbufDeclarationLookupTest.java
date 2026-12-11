package com.hbuf.idea.language.psi;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

public class HbufDeclarationLookupTest extends BasePlatformTestCase {
    public void testDiamondsAndCyclesReturnEachInheritorOnce() {
        myFixture.addFileToProject("types.hbuf", """
                data Root:Leaf = 1 {}
                data Left:Root = 1 {}
                data Right:Root = 1 {}
                data Leaf:Left = 1, Right = 2 {}

                server Alpha:Beta = 1 {}
                server Beta:Alpha = 1 {}
                """);

        ReadAction.run(() -> {
            HbufDataElement root = HbufUtil.findData(getProject(), "Root").get(0);
            Collection<HbufDataElement> children = HbufUtil.getDataSub(root);
            assertEquals(3, children.size());
            assertEquals(Set.of("Left", "Right", "Leaf"),
                    children.stream().map(HbufDataElement::getName).collect(Collectors.toSet()));

            HbufServerElement alpha = HbufUtil.findServer(getProject(), "Alpha").get(0);
            Collection<HbufServerElement> servers = HbufUtil.getServerSub(alpha);
            assertEquals(1, servers.size());
            assertEquals("Beta", servers.iterator().next().getName());
        });
    }

    public void testLookupUpdatesAfterAddingFileAndRenamingDeclaration() {
        assertTrue(ReadAction.compute(() -> HbufUtil.findData(getProject(), "Before").isEmpty()));
        var file = myFixture.addFileToProject("added.hbuf", "data Before {}");
        assertEquals(1, ReadAction.compute(() -> HbufUtil.findData(getProject(), "Before").size()).intValue());

        var documents = PsiDocumentManager.getInstance(getProject());
        var document = documents.getDocument(file);
        assertNotNull(document);
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText("data After {}"));
        documents.commitDocument(document);

        ReadAction.run(() -> {
            assertTrue(HbufUtil.findData(getProject(), "Before").isEmpty());
            assertEquals(1, HbufUtil.findData(getProject(), "After").size());
        });
    }
}
