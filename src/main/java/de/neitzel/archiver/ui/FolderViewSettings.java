package de.neitzel.archiver.ui;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import de.neitzel.archiver.core.LocalArchive;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyLongProperty;
import javafx.beans.property.ReadOnlyLongWrapper;

final class FolderViewSettings {
    private static final String LEGACY_PROFILES = "folderViewProfiles";
    private static final String LOCAL_VIEWS = "archiveFolderViews";
    private static final String PROFILES = "profiles";
    private static final String ASSIGNMENTS = "assignments";
    private static final Gson JSON = new Gson();

    enum StandardProfile {
        STANDARD("Standard"), EMAIL("Email"), SENT("Sent Emails");

        final String id;
        final String title;

        StandardProfile(String title) {
            this.id = "\0" + name();
            this.title = title;
        }

        static StandardProfile of(String id) {
            for (var profile : values()) if (profile.id.equals(id)) return profile;
            return null;
        }
    }

    record FolderKey(LocalArchive archive, String path, String mailRoot) {
        FolderKey(LocalArchive archive, String path) {
            this(archive, path, null);
        }

        FolderKey parent() {
            int slash = path.lastIndexOf('/');
            return path.isEmpty() ? null : new FolderKey(archive, slash < 0 ? "" : path.substring(0, slash), mailRoot);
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

    void initialize(LocalArchive archive) throws IOException {
        if (archive.isReadOnly() || archive.displayProfiles() != null) return;
        JsonObject legacy;
        try {
            legacy = legacyProfiles(archive, settings.read());
        } catch (RuntimeException invalid) {
            throw new IOException("Ungültige Ordneransichten in der Benutzerkonfiguration.", invalid);
        }
        if (!object(legacy, ASSIGNMENTS).isEmpty()) {
            archive.updateDisplayProfiles(current -> current == null ? legacy : null);
        }
    }

    View view(FolderKey key) throws IOException {
        try {
            var local = settings.read();
            var configuration = key.archive().displayProfiles();
            if (configuration == null) configuration = legacyProfiles(key.archive(), local);
            var profiles = new LinkedHashMap<String, FolderLayout>();
            object(configuration, PROFILES).entrySet().forEach(entry ->
                    profiles.put(entry.getKey(), JSON.fromJson(entry.getValue(), FolderLayout.class)));
            var localLayout = JSON.fromJson(object(localFolders(local, key.archive()), key.path()).get("layout"), FolderLayout.class);
            var assignments = object(configuration, ASSIGNMENTS);
            for (var ancestor = key; ancestor != null; ancestor = ancestor.parent()) {
                if (assignments.has(ancestor.path())) {
                    String id = assignments.get(ancestor.path()).getAsString();
                    if (profiles.containsKey(id) || StandardProfile.of(id) != null) {
                        return new View(profiles, id, localLayout);
                    }
                }
                if (ancestor.path().equals(key.mailRoot())) return new View(profiles, StandardProfile.EMAIL.id, localLayout);
            }
            return new View(profiles, StandardProfile.STANDARD.id, localLayout);
        } catch (RuntimeException invalid) {
            throw new IOException("Ungültige Ordneransichten.", invalid);
        }
    }

    void select(FolderKey key, String profile) throws IOException {
        changeProfiles(key, configuration -> {
            if (profile.isEmpty() || StandardProfile.of(profile) != null || object(configuration, PROFILES).has(profile)) {
                assign(configuration, key.path(), profile);
            }
        });
        changed();
    }

    void remember(FolderKey key, FolderLayout layout) throws IOException {
        rememberLayout(key, layout);
        changed();
    }

    void save(FolderKey key, String profile, FolderLayout layout) throws IOException {
        changeProfiles(key, configuration -> {
            var profiles = object(configuration, PROFILES);
            profiles.add(profile, JSON.toJsonTree(layout));
            configuration.add(PROFILES, profiles);
            assign(configuration, key.path(), profile);
        });
        try {
            rememberLayout(key, null);
        } finally {
            changed();
        }
    }

    void delete(FolderKey key, String profile) throws IOException {
        changeProfiles(key, configuration -> {
            var profiles = object(configuration, PROFILES);
            if (profiles.remove(profile) == null) return;
            if (StandardProfile.of(profile) == null) {
                object(configuration, ASSIGNMENTS).entrySet().removeIf(entry -> entry.getValue().getAsString().equals(profile));
            }
        });
        changed();
    }

    private void changeProfiles(FolderKey key, Consumer<JsonObject> edit) throws IOException {
        initialize(key.archive());
        key.archive().updateDisplayProfiles(current -> {
            var configuration = current == null ? new JsonObject() : current;
            edit.accept(configuration);
            return configuration;
        });
    }

    private static void assign(JsonObject configuration, String path, String profile) {
        var assignments = object(configuration, ASSIGNMENTS);
        if (profile.isEmpty()) assignments.remove(path);
        else assignments.addProperty(path, profile);
        configuration.add(ASSIGNMENTS, assignments);
    }

    private void rememberLayout(FolderKey key, FolderLayout layout) throws IOException {
        settings.update(configuration -> {
            var archives = object(configuration, LOCAL_VIEWS);
            var archive = key.archive().getRoot().toString();
            var folders = object(archives, archive);
            var entry = object(folders, key.path());
            if (layout == null && entry.remove("layout") == null) return false;
            if (layout != null) entry.add("layout", JSON.toJsonTree(layout));
            if (entry.isEmpty()) folders.remove(key.path());
            else folders.add(key.path(), entry);
            if (folders.isEmpty()) archives.remove(archive);
            else archives.add(archive, folders);
            configuration.add(LOCAL_VIEWS, archives);
            return true;
        });
    }

    private void changed() {
        revision.set(revision.get() + 1);
    }

    private static JsonObject legacyProfiles(LocalArchive archive, JsonObject local) {
        var profiles = new JsonObject();
        var assignments = new JsonObject();
        var global = object(local, LEGACY_PROFILES);
        localFolders(local, archive).entrySet().forEach(folder -> {
            var entry = folder.getValue().getAsJsonObject();
            if (!entry.has("profile")) return;
            var name = entry.get("profile").getAsString();
            if (global.has(name)) {
                profiles.add(name, global.get(name).deepCopy());
                assignments.addProperty(folder.getKey(), name);
            }
        });
        var configuration = new JsonObject();
        configuration.add(PROFILES, profiles);
        configuration.add(ASSIGNMENTS, assignments);
        return configuration;
    }

    private static JsonObject localFolders(JsonObject configuration, LocalArchive archive) {
        return object(object(configuration, LOCAL_VIEWS), archive.getRoot().toString());
    }

    private static JsonObject object(JsonObject object, String key) {
        return object.has(key) ? object.getAsJsonObject(key) : new JsonObject();
    }
}
