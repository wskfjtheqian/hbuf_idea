package com.hbuf.idea.language.editor;

import java.util.List;

record CodeMerge(List<Change> changes, List<String> skipped) {
    record Change(int offset, String text) {
    }
}
