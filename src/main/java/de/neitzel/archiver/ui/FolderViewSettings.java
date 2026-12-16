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

/** Resolves named and folder-local grid layouts and persists their assignments. */
final class FolderViewSettings {
    /** Legacy profiles used by folder view settings. */
    private static final String LEGACY_PROFILES = "folderViewProfiles";
    /** Local views used by folder view settings. */
    private static final String LOCAL_VIEWS = "archiveFolderViews";
    /** Profiles used by folder view settings. */
    private static final String PROFILES = "profiles";
    /** Assignments used by folder view settings. */
    private static final String ASSIGNMENTS = "assignments";
    /** JSON codec used for the persisted or exchanged archive data. */
    private static final Gson JSON = new Gson();

    /** Built-in folder grid presentation offered alongside saved layouts. */
    enum StandardProfile {
        /** Standard option in the standard profile selection. */
        STANDARD("Standard"),
        /** Email option in the standard profile selection. */
        EMAIL("Email"),
        /** Sent option in the standard profile selection. */
        SENT("Sent Emails");

        /** Identifier used to look up the corresponding record. */
        final String id;
        /** Display name of this built-in folder layout. */
        final String title;

        /**
         * Initializes the standard profile for folder view settings with the supplied title.
         *
         * @param title display name of this built-in folder layout
         */
        StandardProfile(String title) {
            this.id = "\0" + name();
            this.title = title;
        }

        /**
         * Looks up a built-in profile by its stored identifier.
         *
         * @param id identifier used to look up the corresponding record
         * @return identifier of the folder presentation profile
         */
        static StandardProfile of(String id) {
            for (var profile : values()) if (profile.id.equals(id)) return profile;
            return null;
        }
    }

    /**
     * Folder identity scoped by archive and mail root when resolving inherited layouts.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param path location of the file or archive entry
     * @param mailRoot archive-relative root of the mail account containing the folder
     */
    record FolderKey(LocalArchive archive, String path, String mailRoot) {
        /**
         * Initializes the folder key for folder view settings with the supplied archive.
         *
         * @param archive open document archive supplying the inventory and catalog
         * @param path location of the file or archive entry
         */
        FolderKey(LocalArchive archive, String path) {
            this(archive, path, null);
        }

        /**
         * Computes the parent folder key within the current archive.
         *
         * @return the parent folder key within the current archive
         */
        FolderKey parent() {
            int slash = path.lastIndexOf('/');
            return path.isEmpty() ? null : new FolderKey(archive, slash < 0 ? "" : path.substring(0, slash), mailRoot);
        }
    }

    /**
     * Effective profiles, current assignment and local grid-layout override.
     *
     * @param profiles named grid layouts available for assignment to a folder
     * @param profile identifier of the folder presentation profile
     * @param localLayout layout saved specifically for this folder
     */
    record View(Map<String, FolderLayout> profiles, String profile, FolderLayout localLayout) {
        /**
         * Retrieves the saved layout of the selected profile.
         *
         * @return the saved layout of the selected profile
         */
        FolderLayout profileLayout() {
            return profiles.get(profile);
        }
    }

    /** Configuration values used for the operation. */
    private final UserSettings settings;
    /** Ordered off-thread profile reads and writes. */
    final java.util.concurrent.Executor worker = java.util.concurrent.Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("archiver-profiles-", 0).factory());
    /** Revision-scoped views accessed only by the profile worker. */
    private final Map<FolderKey, View> cache = new java.util.concurrent.ConcurrentHashMap<>();

    /** Drops retained folder keys after all already queued edits for this archive.
     * @param archive closed session
     */
    void release(LocalArchive archive) {
        worker.execute(() -> cache.keySet().removeIf(key -> key.archive() == archive));
    }

    /** Reads each folder once per revision on the worker.
     * @param key selected folder
     * @return effective profile
     * @throws IOException on invalid settings
     */
    View cachedView(FolderKey key) throws IOException {
        var result = cache.get(key);
        if (result == null) {
            result = view(key);
            cache.put(key, result);
        }
        return result;
    }

    /** Change counter observed by open grids to reload their saved profiles. */
    private final ReadOnlyLongWrapper layoutRevision = new ReadOnlyLongWrapper();

    /**
     * Initializes the folder view settings with the supplied settings.
     *
     * @param settings configuration values used for the operation
     */
    FolderViewSettings(UserSettings settings) {
        this.settings = settings;
    }

    /**
     * Exposes observable revision for bindings in folder view settings.
     *
     * @return the observable revision used by the view
     */
    ReadOnlyLongProperty revisionProperty() {
        return layoutRevision.getReadOnlyProperty();
    }

    /**
     * Initializes archive-local display profiles, migrating older values when appropriate.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @throws IOException if legacy settings are invalid or cannot be transferred into the archive
     */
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

    /**
     * Resolves the effective presentation settings and overrides for a folder.
     *
     * @param key archive and folder path whose presentation is selected
     * @return prepared JavaFX content and its cleanup action
     * @throws IOException if the stored folder layouts are malformed or unavailable
     */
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

    /**
     * Changes the folder's assigned profile.
     *
     * @param key archive and folder path whose presentation is selected
     * @param profile identifier of the folder presentation profile
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    void select(FolderKey key, String profile) throws IOException {
        changeProfiles(key, configuration -> {
            if (profile.isEmpty() || StandardProfile.of(profile) != null || object(configuration, PROFILES).has(profile)) {
                assign(configuration, key.path(), profile);
            }
        });
        changed();
    }

    /**
     * Stores the current folder layout and notifies observers.
     *
     * @param key archive and folder path whose presentation is selected
     * @param layout grid presentation to capture or restore
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    void remember(FolderKey key, FolderLayout layout) throws IOException {
        rememberLayout(key, layout);
        changed();
    }

    /**
     * Persists a named grid profile and its assignment.
     *
     * @param key archive and folder path whose presentation is selected
     * @param profile identifier of the folder presentation profile
     * @param layout grid presentation to capture or restore
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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

    /**
     * Removes a named profile and updates its stored assignments.
     *
     * @param key archive and folder path whose presentation is selected
     * @param profile identifier of the folder presentation profile
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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

    /**
     * Applies the requested changes to the stored presentation profiles.
     *
     * @param key archive and folder path whose presentation is selected
     * @param edit change to apply to the document or settings
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private void changeProfiles(FolderKey key, Consumer<JsonObject> edit) throws IOException {
        initialize(key.archive());
        key.archive().updateDisplayProfiles(current -> {
            var configuration = current == null ? new JsonObject() : current;
            edit.accept(configuration);
            return configuration;
        });
    }

    /**
     * Updates the profile assigned to the selected folder path.
     *
     * @param configuration persisted connection or display configuration
     * @param path location of the file or archive entry
     * @param profile identifier of the folder presentation profile
     */
    private static void assign(JsonObject configuration, String path, String profile) {
        var assignments = object(configuration, ASSIGNMENTS);
        if (profile.isEmpty()) assignments.remove(path);
        else assignments.addProperty(path, profile);
        configuration.add(ASSIGNMENTS, assignments);
    }

    /**
     * Stores the current layout for this folder or named profile.
     *
     * @param key archive and folder path whose presentation is selected
     * @param layout grid presentation to capture or restore
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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

    /** Advances the revision observed by folder-view controls. */
    private void changed() {
        cache.clear();
        Runnable notify = () -> layoutRevision.set(layoutRevision.get() + 1);
        if (javafx.application.Platform.isFxApplicationThread()) notify.run();
        else {
            try { javafx.application.Platform.runLater(notify); }
            catch (IllegalStateException beforeToolkit) { notify.run(); }
        }
    }

    /**
     * Reads presentation profiles from the earlier settings format.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param local locally captured state or configuration
     * @return persisted connection or display configuration
     */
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

    /**
     * Resolves the per-folder presentation settings for the archive.
     *
     * @param configuration persisted connection or display configuration
     * @param archive open document archive supplying the inventory and catalog
     * @return the per-folder presentation settings for the archive
     */
    private static JsonObject localFolders(JsonObject configuration, LocalArchive archive) {
        return object(object(configuration, LOCAL_VIEWS), archive.getRoot().toString());
    }

    /**
     * Looks up a nested settings object or supplies an empty object when absent.
     *
     * @param object object identifier or JSON object being processed
     * @param key lookup key within the current collection or archive
     * @return JSON response or configuration object
     */
    private static JsonObject object(JsonObject object, String key) {
        return object.has(key) ? object.getAsJsonObject(key) : new JsonObject();
    }
}
