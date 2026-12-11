package com.hbuf.idea.language.navigation;

import com.hbuf.idea.language.HbufIcons;
import com.hbuf.idea.language.navigation.GeneratedHbufSymbols.Kind;
import com.hbuf.idea.language.navigation.GeneratedHbufSymbols.Symbol;
import com.hbuf.idea.language.psi.*;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationUtil;
import com.intellij.icons.AllIcons;
import com.intellij.navigation.GotoRelatedItem;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.FakePsiElement;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.awt.RelativePoint;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class HbufGeneratedNavigation extends RelatedItemLineMarkerProvider {
    private static final Pattern OUTPUT_NAME = Pattern.compile("(.+)\\.(data|enum|server)\\.(go|ts)");
    private static final Set<PsiElement> NO_ANCHORS = Set.of();

    @Override
    public String getName() {
        return "Hbuf generated code navigation";
    }

    @Override
    public void collectNavigationMarkers(@NotNull List<? extends PsiElement> elements,
                                         @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result,
                                         boolean forNavigation) {
        if (elements.isEmpty() || DumbService.isDumb(elements.get(0).getProject())) {
            return;
        }
        Map<PsiFile, Set<PsiElement>> anchors = new HashMap<>();
        for (var element : elements) {
            if (element.getFirstChild() == null && element.getTextLength() > 0) {
                var file = element.getContainingFile();
                if (file != null && file.getVirtualFile() != null) {
                    var leaves = anchors.computeIfAbsent(file, candidate ->
                            candidate instanceof HbufFile || OUTPUT_NAME.matcher(candidate.getName()).matches()
                                    ? new HashSet<>() : NO_ANCHORS);
                    if (leaves != NO_ANCHORS) {
                        leaves.add(element);
                    }
                }
            }
        }
        anchors.forEach((file, leaves) -> {
            if (file instanceof HbufFile source) {
                addHbufMarkers(source, leaves, result);
            } else {
                addGeneratedMarkers(file, leaves, result);
            }
        });
    }

    private static void addHbufMarkers(HbufFile source, Set<PsiElement> anchors,
                                       Collection<? super RelatedItemLineMarkerInfo<?>> markers) {
        Map<Kind, List<OutputFile>> outputFiles = new HashMap<>();
        for (var anchor : anchors) {
            if (!(anchor.getParent() instanceof HbufNameElement name)) {
                continue;
            }
            var declaration = declaration(name);
            if (declaration == null) {
                continue;
            }
            List<PsiElement> targets = new ArrayList<>();
            for (var output : outputFiles.computeIfAbsent(declaration.kind(), kind -> findOutputs(source, kind))) {
                Symbol symbol = declaration.generatedName(output.go());
                for (int offset : output.symbols().getOrDefault(symbol, List.of())) {
                    targets.add(new GeneratedTarget(source, output.file(), symbol.name(), offset));
                }
            }
            addMarker(anchor, anchor.getTextRange(), targets, AllIcons.Gutter.ImplementedMethod,
                    "Go to generated Go or TypeScript", markers);
        }
    }

    private record OutputFile(VirtualFile file, boolean go, Map<Symbol, List<Integer>> symbols) {
    }

    private static List<OutputFile> findOutputs(HbufFile source, Kind kind) {
        List<OutputFile> outputs = new ArrayList<>();
        Project project = source.getProject();
        String stem = source.getVirtualFile().getNameWithoutExtension();
        String kindSuffix = "." + kind.name().toLowerCase(Locale.ROOT);
        String goPackage = goPackage(source);
        for (String extension : List.of("go", "ts")) {
            boolean go = extension.equals("go");
            String filename = stem + kindSuffix + "." + extension;
            var candidates = new LinkedHashSet<>(
                    FilenameIndex.getVirtualFilesByName(filename, GlobalSearchScope.projectScope(project)));
            if (!go) {
                addWebApiOutput(source.getVirtualFile(), filename, candidates);
            }
            for (VirtualFile file : candidates) {
                if (!go || matchesGoPackage(file, goPackage)) {
                    outputs.add(new OutputFile(file, go, generatedSymbols(project, file, kind, go)));
                }
            }
        }
        return outputs;
    }

    private static void addWebApiOutput(VirtualFile source, String filename, LinkedHashSet<VirtualFile> candidates) {
        var sourceDirectory = source.getParent();
        var root = sourceDirectory.getParent();
        if (!sourceDirectory.getName().equals("hbuf") || root == null || root.getParent() == null
                || root.findChild("build_hbuf.sh") == null) {
            return;
        }
        var output = root.getParent().findFileByRelativePath("web_api/" + filename);
        if (output != null) {
            candidates.add(output);
        }
    }

    private static void addGeneratedMarkers(PsiFile file, Set<PsiElement> anchors,
                                            Collection<? super RelatedItemLineMarkerInfo<?>> markers) {
        VirtualFile output = file.getVirtualFile();
        var filename = OUTPUT_NAME.matcher(output.getName());
        if (!filename.matches()) {
            return;
        }
        Kind kind = Kind.valueOf(filename.group(2).toUpperCase(Locale.ROOT));
        boolean go = filename.group(3).equals("go");
        Project project = file.getProject();
        Map<Symbol, List<PsiElement>> sourceDeclarations = new HashMap<>();
        for (VirtualFile candidate : FilenameIndex.getVirtualFilesByName(
                filename.group(1) + ".hbuf", GlobalSearchScope.projectScope(project))) {
            if (!(PsiManager.getInstance(project).findFile(candidate) instanceof HbufFile source)
                    || (go && !matchesGoPackage(output, goPackage(source)))) {
                continue;
            }
            for (HbufNameElement name : PsiTreeUtil.findChildrenOfType(source, HbufNameElement.class)) {
                var declaration = declaration(name);
                if (declaration != null && declaration.kind() == kind) {
                    sourceDeclarations.computeIfAbsent(declaration.generatedName(go), ignored -> new ArrayList<>()).add(name);
                }
            }
        }
        if (sourceDeclarations.isEmpty()) {
            return;
        }
        generatedSymbols(project, output, kind, go).forEach((symbol, offsets) -> {
            var targets = sourceDeclarations.get(symbol);
            if (targets == null) {
                return;
            }
            for (int offset : offsets) {
                var anchor = file.findElementAt(offset);
                if (anchors.contains(anchor)) {
                    addMarker(anchor, TextRange.from(offset, symbol.name().length()), targets, HbufIcons.GO_UP,
                            "Go to Hbuf declaration", markers);
                }
            }
        });
    }

    private static void addMarker(PsiElement anchor, TextRange range, List<PsiElement> targets, Icon icon,
                                  String title, Collection<? super RelatedItemLineMarkerInfo<?>> markers) {
        if (targets.isEmpty()) {
            return;
        }
        var items = targets.stream().map(target -> new GotoRelatedItem(target) {
            @Override
            public String getCustomName() {
                if (target instanceof GeneratedTarget generated) {
                    String language = "go".equals(generated.file.getExtension()) ? "Go" : "TypeScript";
                    return language + " · " + generated.getName();
                }
                return null;
            }

            @Override
            public String getCustomContainerName() {
                return target instanceof GeneratedTarget generated ? generated.getLocationString() : null;
            }
        }).toList();
        markers.add(new RelatedItemLineMarkerInfo<>(anchor, range, icon,
                ignored -> title, (event, ignored) -> {
                    if (items.size() == 1) {
                        items.get(0).navigate();
                    } else if (event != null) {
                        NavigationUtil.getRelatedItemsPopup(items, title).show(new RelativePoint(event));
                    } else {
                        NavigationUtil.getRelatedItemsPopup(items, title).showInFocusCenter();
                    }
                }, GutterIconRenderer.Alignment.CENTER, () -> items));
    }

    private static Map<Symbol, List<Integer>> generatedSymbols(Project project, VirtualFile file, Kind kind, boolean go) {
        var document = FileDocumentManager.getInstance().getDocument(file);
        var psiFile = PsiManager.getInstance(project).findFile(file);
        if (document != null && psiFile != null) {
            return CachedValuesManager.getCachedValue(psiFile, () -> CachedValueProvider.Result.create(
                    GeneratedHbufSymbols.read(document.getImmutableCharSequence(), kind, go), document));
        }
        try {
            var text = document != null ? document.getImmutableCharSequence() : VfsUtilCore.loadText(file);
            return GeneratedHbufSymbols.read(text, kind, go);
        } catch (IOException ignored) {
            return Map.of();
        }
    }

    private static @Nullable String goPackage(HbufFile file) {
        for (var declaration : PsiTreeUtil.getChildrenOfTypeAsList(file, HbufPackageElement.class)) {
            if (declaration.getIdent().textMatches("go")) {
                String value = declaration.getString().getText();
                return value.length() > 2 ? value.substring(1, value.length() - 1).replace('.', '/') : null;
            }
        }
        return null;
    }

    private static boolean matchesGoPackage(VirtualFile output, @Nullable String goPackage) {
        return goPackage != null && output.getParent().getPath().endsWith("/" + goPackage);
    }

    private static @Nullable Declaration declaration(HbufNameElement name) {
        PsiElement parent = name.getParent();
        String text = name.getName();
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (parent instanceof HbufDataElement data && data.getIdentName() == name) {
            return new Declaration(Kind.DATA, null, text);
        }
        if (parent instanceof HbufEnumElement enumeration && enumeration.getIdentName() == name) {
            return new Declaration(Kind.ENUM, null, text);
        }
        if (parent instanceof HbufServerElement server && server.getIdentName() == name) {
            return new Declaration(Kind.SERVER, null, text);
        }
        if (parent instanceof HbufDataFieldElement field && field.getIdentName() == name) {
            var data = PsiTreeUtil.getParentOfType(field, HbufDataElement.class);
            return data == null ? null : new Declaration(Kind.DATA, data.getName(), text);
        }
        if (parent instanceof HbufEnumFieldElement field && field.getIdentName() == name) {
            var enumeration = PsiTreeUtil.getParentOfType(field, HbufEnumElement.class);
            return enumeration == null ? null : new Declaration(Kind.ENUM, enumeration.getName(), text);
        }
        if (parent instanceof HbufServerFuncElement method && method.getIdentName() == name) {
            var server = PsiTreeUtil.getParentOfType(method, HbufServerElement.class);
            return server == null ? null : new Declaration(Kind.SERVER, server.getName(), text);
        }
        return null;
    }

    private record Declaration(Kind kind, @Nullable String owner, String name) {
        Symbol generatedName(boolean go) {
            String pascal = pascalCase(name);
            if (owner == null) {
                return new Symbol(null, pascal);
            }
            String generatedOwner = pascalCase(owner);
            String member = kind == Kind.ENUM
                    ? (go ? generatedOwner + pascal : enumConstant(name))
                    : (go ? pascal : lowerFirst(pascal));
            return new Symbol(generatedOwner, member);
        }
    }

    private static String pascalCase(String name) {
        StringBuilder result = new StringBuilder();
        for (String part : name.split("_")) {
            if (!part.isEmpty()) {
                int first = part.codePointAt(0);
                result.appendCodePoint(Character.toUpperCase(first)).append(part.substring(Character.charCount(first)));
            }
        }
        return result.toString();
    }

    private static String lowerFirst(String name) {
        int first = name.codePointAt(0);
        return new StringBuilder().appendCodePoint(Character.toLowerCase(first))
                .append(name.substring(Character.charCount(first))).toString();
    }

    private static String enumConstant(String name) {
        return name.replaceAll("(?<!^)(?<!_)(?=[A-Z])", "_").toUpperCase(Locale.ROOT);
    }

    private static final class GeneratedTarget extends FakePsiElement {
        private final HbufFile source;
        private final VirtualFile file;
        private final String name;
        private final int offset;

        private GeneratedTarget(HbufFile source, VirtualFile file, String name, int offset) {
            this.source = source;
            this.file = file;
            this.name = name;
            this.offset = offset;
        }

        @Override
        public PsiElement getParent() {
            var targetFile = PsiManager.getInstance(getProject()).findFile(file);
            return targetFile != null ? targetFile : source;
        }

        @Override
        public @NotNull Project getProject() {
            return source.getProject();
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getLocationString() {
            return file.getPresentableUrl();
        }

        @Override
        public TextRange getTextRange() {
            return TextRange.from(offset, name.length());
        }

        @Override
        public int getTextOffset() {
            return offset;
        }

        @Override
        public boolean canNavigate() {
            return file.isValid();
        }

        @Override
        public boolean canNavigateToSource() {
            return canNavigate();
        }

        @Override
        public void navigate(boolean requestFocus) {
            new OpenFileDescriptor(getProject(), file, offset).navigate(requestFocus);
        }
    }
}
