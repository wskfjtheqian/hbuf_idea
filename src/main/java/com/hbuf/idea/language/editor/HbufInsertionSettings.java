package com.hbuf.idea.language.editor;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.util.messages.Topic;
import org.jdom.Verifier;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@Service(Service.Level.PROJECT)
@State(name = "HbufCodeInsertionSettings", storages = {
        @Storage(value = "hbufCodeGeneration.xml", usePathMacroManager = false),
        @Storage(value = StoragePathMacros.WORKSPACE_FILE, deprecated = true)
})
public final class HbufInsertionSettings implements PersistentStateComponent<HbufInsertionSettings.SettingsState> {
    private static final Logger LOG = Logger.getInstance(HbufInsertionSettings.class);

    static final Topic<Runnable> TEMPLATES_CHANGED = Topic.create(
            "Hbuf generation templates changed", Runnable.class, Topic.BroadcastDirection.NONE);

    public static final class SettingsState {
        public List<StoredDestination> destinations = new ArrayList<>();
        public List<StoredTemplate> templates = new ArrayList<>();
    }

    public static final class StoredDestination {
        public String kind = "";
        public String path = "";
    }

    public static final class StoredTemplate {
        public String kind = "";
        public String text = "";
        public String utf8 = "";
    }

    private record Configuration(Map<String, String> destinations, Map<String, String> templates) {
        private Configuration {
            destinations = Map.copyOf(destinations);
            templates = Map.copyOf(templates);
        }
    }

    private final Project project;
    private final AtomicReference<Configuration> configuration = new AtomicReference<>(new Configuration(Map.of(), Map.of()));

    public HbufInsertionSettings(Project project) {
        this.project = project;
    }

    public static HbufInsertionSettings getInstance(Project project) {
        return project.getService(HbufInsertionSettings.class);
    }

    Map<String, String> getDestinations() {
        return configuration.get().destinations();
    }

    public Map<String, String> getTemplates() {
        return configuration.get().templates();
    }

    void setConfiguration(Map<String, String> destinations, Map<String, String> templates) {
        Configuration next = new Configuration(destinations, templates);
        Configuration previous = configuration.getAndSet(next);
        if (!previous.templates().equals(next.templates()) && !project.isDisposed()) {
            project.getMessageBus().syncPublisher(TEMPLATES_CHANGED).run();
        }
    }

    @Override
    public @NotNull SettingsState getState() {
        Configuration snapshot = configuration.get();
        SettingsState state = new SettingsState();
        snapshot.destinations().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            StoredDestination stored = new StoredDestination();
            stored.kind = entry.getKey();
            stored.path = entry.getValue();
            state.destinations.add(stored);
        });
        snapshot.templates().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            StoredTemplate stored = new StoredTemplate();
            stored.kind = entry.getKey();
            String text = entry.getValue();
            // The IDE XML writer filters individual UTF-16 units, including surrogate pairs.
            if (text.chars().allMatch(Verifier::isXMLCharacter)) {
                stored.text = text;
            } else {
                stored.utf8 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
            }
            state.templates.add(stored);
        });
        return state;
    }

    @Override
    public void loadState(@NotNull SettingsState state) {
        Map<String, String> destinations = new LinkedHashMap<>();
        for (StoredDestination stored : state.destinations) {
            if (!stored.kind.isBlank() && !stored.path.isBlank()) {
                destinations.put(stored.kind, stored.path);
            }
        }
        Map<String, String> templates = new LinkedHashMap<>();
        for (StoredTemplate stored : state.templates) {
            if (!stored.kind.isBlank()) {
                try {
                    String text = stored.utf8.isEmpty() ? stored.text
                            : new String(Base64.getDecoder().decode(stored.utf8), StandardCharsets.UTF_8);
                    templates.put(stored.kind, text);
                } catch (IllegalArgumentException error) {
                    LOG.warn("Could not decode Hbuf template for " + stored.kind, error);
                }
            }
        }
        setConfiguration(destinations, templates);
    }
}
