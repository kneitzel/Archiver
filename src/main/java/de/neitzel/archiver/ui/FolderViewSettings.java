package de.neitzel.archiver.ui;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyLongWrapper;

final class FolderViewSettings {
    private static final String PROFILES = "folderViewProfiles";
    private static final String ARCHIVES = "archiveFolderViews";
    private static final Gson JSON = new Gson();

    record FolderKey(Path archive, String path) {
        FolderKey parent() {
            int slash = path.lastIndexOf('/');
            return path.isEmpty() ? null : new FolderKey(archive, slash < 0 ? "" : path.substring(0, slash));
        }
    }

    record View(Map<String, FolderLayout> profiles, String profile, FolderLayout localLayout) {
        FolderLayout profileLayout() {
            return profiles.get(profile);
        }
    }

    private final UserSettings settings;
    private final ReadOnlyLongWrapper revision = new ReadOnlyLongWrapper();

    FolderViewSettings(UserSettings settings) {
        this.settings = settings;
    }

    ReadOnlyLongProperty revisionProperty() {
        return revision.getReadOnlyProperty();
    }

    View view(FolderKey key) throws IOException {
        try {
            var configuration = settings.read();
            var profiles = new LinkedHashMap<String, FolderLayout>();
            object(configuration, PROFILES).entrySet().forEach(entry ->
                    profiles.put(entry.getKey(), JSON.fromJson(entry.getValue(), FolderLayout.class)));
            var local = layout(folder(configuration, key), "layout");
            for (var ancestor = key; ancestor != null; ancestor = ancestor.parent()) {
                var entry = folder(configuration, ancestor);
                if (!entry.has("profile")) continue;
                String name = entry.get("profile").getAsString();
                if (profiles.containsKey(name)) return new View(profiles, name, local);
            }
            return new View(profiles, "", local);
        } catch (RuntimeException invalid) {
            throw new IOException("Ungültige Ordneransichten in der Benutzerkonfiguration.", invalid);
        }
    }

    void select(FolderKey key, String profile) throws IOException {
        change(configuration -> updateFolder(configuration, key, entry -> {
            if (profile.isEmpty()) entry.remove("profile");
            else entry.addProperty("profile", profile);
        }));
    }

    void remember(FolderKey key, FolderLayout layout) throws IOException {
        change(configuration -> updateFolder(configuration, key, entry -> {
            if (layout == null) entry.remove("layout");
            else entry.add("layout", JSON.toJsonTree(layout));
        }));
    }

    void save(FolderKey key, String profile, FolderLayout layout) throws IOException {
        change(configuration -> {
            var profiles = object(configuration, PROFILES);
            profiles.add(profile, JSON.toJsonTree(layout));
            configuration.add(PROFILES, profiles);
            updateFolder(configuration, key, entry -> {
                entry.addProperty("profile", profile);
                entry.remove("layout");
            });
        });
    }

    private void change(java.util.function.Consumer<JsonObject> edit) throws IOException {
        settings.update(configuration -> {
            edit.accept(configuration);
            return true;
        });
        revision.set(revision.get() + 1);
    }

    private static void updateFolder(JsonObject configuration, FolderKey key, java.util.function.Consumer<JsonObject> edit) {
        var archives = object(configuration, ARCHIVES);
        var folders = object(archives, key.archive().toString());
        var entry = object(folders, key.path());
        edit.accept(entry);
        if (entry.isEmpty()) folders.remove(key.path());
        else folders.add(key.path(), entry);
        if (folders.isEmpty()) archives.remove(key.archive().toString());
        else archives.add(key.archive().toString(), folders);
        configuration.add(ARCHIVES, archives);
    }

    private static JsonObject folder(JsonObject configuration, FolderKey key) {
        return object(object(object(configuration, ARCHIVES), key.archive().toString()), key.path());
    }

    private static JsonObject object(JsonObject object, String key) {
        return object.has(key) ? object.getAsJsonObject(key) : new JsonObject();
    }

    private static FolderLayout layout(JsonObject object, String key) {
        return JSON.fromJson(object.get(key), FolderLayout.class);
    }
}
