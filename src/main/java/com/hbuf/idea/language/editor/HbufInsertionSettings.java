package com.hbuf.idea.language.editor;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service(Service.Level.PROJECT)
@State(name = "HbufCodeInsertionSettings", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class HbufInsertionSettings implements PersistentStateComponent<HbufInsertionSettings.SettingsState> {
    public static final class SettingsState {
        public List<StoredDestination> destinations = new ArrayList<>();
    }

    public static final class StoredDestination {
        public String kind = "";
        public String path = "";
    }

    private volatile Map<String, String> destinations = Map.of();

    static HbufInsertionSettings getInstance(Project project) {
        return project.getService(HbufInsertionSettings.class);
    }

    Map<String, String> getDestinations() {
        return destinations;
    }

    void setDestinations(Map<String, String> destinations) {
        this.destinations = Map.copyOf(destinations);
    }

    @Override
    public @NotNull SettingsState getState() {
        SettingsState state = new SettingsState();
        destinations.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            StoredDestination stored = new StoredDestination();
            stored.kind = entry.getKey();
            stored.path = entry.getValue();
            state.destinations.add(stored);
        });
        return state;
    }

    @Override
    public void loadState(@NotNull SettingsState state) {
        Map<String, String> loaded = new LinkedHashMap<>();
        for (StoredDestination stored : state.destinations) {
            if (!stored.kind.isBlank() && !stored.path.isBlank()) {
                loaded.put(stored.kind, stored.path);
            }
        }
        setDestinations(loaded);
    }
}
