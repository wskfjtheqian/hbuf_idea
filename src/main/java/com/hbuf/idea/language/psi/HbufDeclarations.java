package com.hbuf.idea.language.psi;

import com.hbuf.idea.language.HbufFileType;
import com.hbuf.idea.language.HbufLanguage;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.util.PsiTreeUtil;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class HbufDeclarations {
    private static final Key<CachedValue<HbufDeclarations>> CACHE = Key.create("hbuf.project.declarations");
    private static final HbufDeclarations EMPTY = new HbufDeclarations();

    final Symbols<HbufDataElement> data = new Symbols<>();
    final Symbols<HbufEnumElement> enums = new Symbols<>();
    final Symbols<HbufServerElement> servers = new Symbols<>();

    private HbufDeclarations() {
    }

    static HbufDeclarations get(Project project) {
        var dumbService = DumbService.getInstance(project);
        if (dumbService.isDumb()) {
            return EMPTY;
        }
        return CachedValuesManager.getManager(project).getCachedValue(project, CACHE, () ->
                CachedValueProvider.Result.create(load(project),
                        PsiModificationTracker.getInstance(project).forLanguage(HbufLanguage.INSTANCE),
                        ProjectRootModificationTracker.getInstance(project),
                        VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS, dumbService.getModificationTracker()), false);
    }

    private static HbufDeclarations load(Project project) {
        var declarations = new HbufDeclarations();
        var manager = PsiManager.getInstance(project);
        for (var file : FileTypeIndex.getFiles(HbufFileType.INSTANCE, GlobalSearchScope.allScope(project))) {
            ProgressManager.checkCanceled();
            if (manager.findFile(file) instanceof HbufFile hbuf) {
                for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(hbuf, PsiNamedElement.class)) {
                    if (declaration instanceof HbufDataElement data) {
                        declarations.data.add(data, data.getExtendList());
                    } else if (declaration instanceof HbufEnumElement enumeration) {
                        declarations.enums.add(enumeration, List.of());
                    } else if (declaration instanceof HbufServerElement server) {
                        declarations.servers.add(server, server.getExtendList());
                    }
                }
            }
        }
        return declarations;
    }

    static final class Symbols<T extends PsiNamedElement> {
        private final List<T> all = new ArrayList<>();
        private final Map<String, List<T>> byName = new HashMap<>();
        private final Map<String, List<T>> byBaseName = new HashMap<>();

        private void add(T declaration, Collection<HbufExtendsElement> bases) {
            all.add(declaration);
            byName.computeIfAbsent(declaration.getName(), ignored -> new ArrayList<>()).add(declaration);
            for (var base : bases) {
                byBaseName.computeIfAbsent(base.getIdentName().getName(), ignored -> new ArrayList<>()).add(declaration);
            }
        }

        List<T> all() {
            return Collections.unmodifiableList(all);
        }

        List<T> named(String name) {
            return Collections.unmodifiableList(byName.getOrDefault(name, List.of()));
        }

        List<T> inheritors(T root) {
            var visited = new LinkedHashSet<T>();
            var pending = new ArrayDeque<T>();
            visited.add(root);
            pending.add(root);
            while (!pending.isEmpty()) {
                ProgressManager.checkCanceled();
                for (T child : byBaseName.getOrDefault(pending.remove().getName(), List.of())) {
                    if (visited.add(child)) {
                        pending.add(child);
                    }
                }
            }
            visited.remove(root);
            return new ArrayList<>(visited);
        }
    }
}
