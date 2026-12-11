package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.HbufFileType;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorPolicy;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jdom.Element;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;

public class HbufEditorProvider implements FileEditorProvider {
    private static final String SELECTED_DATA = "selected-data";

    @Override
    public boolean accept(@NotNull Project project, @NotNull VirtualFile file) {
        return file.getFileType() instanceof HbufFileType;
    }

    @Override
    public @NotNull FileEditor createEditor(@NotNull Project project, @NotNull VirtualFile file) {
        return new HbufFileEditor(project, file);
    }

    @Override
    public @NotNull FileEditorState readState(@NotNull Element element, @NotNull Project project, @NotNull VirtualFile file) {
        return new HbufFileEditor.State(element.getAttributeValue(SELECTED_DATA));
    }

    @Override
    public void writeState(@NotNull FileEditorState state, @NotNull Project project, @NotNull Element element) {
        if (state instanceof HbufFileEditor.State hbufState) {
            if (hbufState.selectedDataName() == null) {
                element.removeAttribute(SELECTED_DATA);
            } else {
                element.setAttribute(SELECTED_DATA, hbufState.selectedDataName());
            }
        }
    }

    @Override
    public @NotNull @NonNls String getEditorTypeId() {
        return "hbuf-editor";
    }

    @Override
    public @NotNull FileEditorPolicy getPolicy() {
        return FileEditorPolicy.NONE;
    }

}
