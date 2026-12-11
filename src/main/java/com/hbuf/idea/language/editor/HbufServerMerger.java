package com.hbuf.idea.language.editor;

import com.hbuf.idea.language.psi.HbufDataElement;
import com.hbuf.idea.language.psi.HbufEnumElement;
import com.hbuf.idea.language.psi.HbufFile;
import com.hbuf.idea.language.psi.HbufServerElement;
import com.hbuf.idea.language.psi.HbufServerFuncElement;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.hbuf.idea.language.editor.HbufMergeText.declarationEnd;
import static com.hbuf.idea.language.editor.HbufMergeText.declarationStart;
import static com.hbuf.idea.language.editor.HbufMergeText.parse;

final class HbufServerMerger {
    private static final int MAX_RPC_ID = 0xFFFF;

    private HbufServerMerger() {
    }

    static CodeMerge merge(Project project, String existing, String generated, String targetPath) {
        HbufFile target = parse(project, existing, "target file " + targetPath);
        HbufFile output = parse(project, generated, "generated Hbuf for " + targetPath);
        List<HbufServerElement> servers = PsiTreeUtil.getChildrenOfTypeAsList(output, HbufServerElement.class);
        if (servers.size() != 1) {
            throw new IllegalArgumentException("Expected one generated Hbuf server for " + targetPath);
        }
        HbufServerElement incoming = servers.get(0);
        String serverName = incoming.getName();
        List<HbufServerElement> targetServers = PsiTreeUtil.getChildrenOfTypeAsList(target, HbufServerElement.class);
        List<HbufServerElement> matches = targetServers.stream()
                .filter(server -> serverName.equals(server.getName())).toList();
        if (matches.size() > 1) {
            throw new IllegalArgumentException("Multiple servers named " + serverName + " in " + targetPath);
        }

        Set<String> dataNames = new HashSet<>();
        for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(target, HbufDataElement.class)) {
            dataNames.add(declaration.getName());
        }
        Set<String> otherNames = new HashSet<>();
        for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(target, HbufEnumElement.class)) {
            otherNames.add(declaration.getName());
        }
        targetServers.forEach(server -> otherNames.add(server.getName()));

        List<CodeMerge.Change> changes = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> topLevel = new ArrayList<>();
        if (matches.isEmpty()) {
            if (dataNames.contains(serverName) || otherNames.contains(serverName)) {
                throw declarationConflict(serverName, targetPath);
            }
            if (!incoming.getFuncts().isEmpty()) {
                topLevel.add(declarationText(generated, incoming));
                otherNames.add(serverName);
            }
        } else {
            addMethods(existing, generated, matches.get(0), incoming, targetPath, changes, skipped);
        }

        for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(output, HbufDataElement.class)) {
            String name = declaration.getName();
            if (otherNames.contains(name)) {
                throw declarationConflict(name, targetPath);
            }
            if (dataNames.add(name)) {
                topLevel.add(declarationText(generated, declaration));
            } else {
                skipped.add("data " + name);
            }
        }
        if (!topLevel.isEmpty()) {
            String separator = existing.isBlank() || existing.endsWith("\n\n") ? ""
                    : existing.endsWith("\n") ? "\n" : "\n\n";
            changes.add(new CodeMerge.Change(existing.length(), separator + String.join("\n\n", topLevel) + '\n'));
        }
        return new CodeMerge(changes, skipped);
    }

    private static void addMethods(String existing, String generated, HbufServerElement target, HbufServerElement incoming,
                                   String targetPath, List<CodeMerge.Change> changes, List<String> skipped) {
        Set<String> names = new HashSet<>();
        for (var method : target.getFuncts()) {
            names.add(method.getName());
        }
        List<HbufServerFuncElement> additions = new ArrayList<>();
        for (var method : incoming.getFuncts()) {
            if (names.add(method.getName())) {
                additions.add(method);
            } else {
                skipped.add(target.getName() + '.' + method.getName());
            }
        }
        if (additions.isEmpty()) {
            return;
        }

        long lastId = 0;
        for (var method : target.getFuncts()) {
            try {
                lastId = Math.max(lastId, method.getNumber());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid RPC ID in " + target.getName() + '.' + method.getName(), e);
            }
        }
        if (lastId > MAX_RPC_ID - additions.size()) {
            throw new IllegalArgumentException("No subsequent RPC IDs are available for " + target.getName() + " in " + targetPath);
        }
        List<String> methods = new ArrayList<>();
        for (var method : additions) {
            int start = declarationStart(generated, method);
            int end = declarationEnd(generated, method);
            var id = method.getId().getTextRange();
            methods.add(generated.substring(start, id.getStartOffset()) + (++lastId)
                    + generated.substring(id.getEndOffset(), end));
        }

        changes.add(HbufMergeText.appendMembers(existing, target.getServerBody().getNode(), methods,
                !target.getFuncts().isEmpty(), "server " + target.getName() + " in " + targetPath));
    }

    private static String declarationText(String text, PsiElement declaration) {
        return text.substring(declarationStart(text, declaration), declarationEnd(text, declaration));
    }

    private static IllegalArgumentException declarationConflict(String name, String targetPath) {
        return new IllegalArgumentException("Hbuf declaration " + name + " conflicts with a different declaration in " + targetPath);
    }
}
