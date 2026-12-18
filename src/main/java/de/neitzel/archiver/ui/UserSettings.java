package de.neitzel.archiver.ui;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Persists user-specific archive history, open modes, visibility settings and language.
 */
final class UserSettings {
    /** Shared settings path, without eager language or file reads. */
    static final UserSettings DEFAULT = new UserSettings(
            de.neitzel.core.config.ApplicationDirectories.configurationDirectory("Archiver").resolve("config.json"));
    /** Configuration file. */
    @lombok.Getter @lombok.experimental.Accessors(fluent = true)
    private final Path file;
    /** Recent locations for synchronous menu population. */
    private volatile List<ArchiveLocation> recentLocations = List.of();

    /** Creates the shared settings store.
     * @param file configuration file
     */
    UserSettings(Path file) { this.file = file; }

    /** Returns the last successfully read history without touching the file system.
     * @return recent archives
     */
    List<ArchiveLocation> recent() { return recentLocations; }

    /** Default hidden files used by user settings. */
    static final String DEFAULT_HIDDEN_FILES = "\\.DS_Store";
    /**
     * Previously opened archive path with the access mode to restore.
     *
     * @param path location of the file or archive entry
     * @param readOnly whether archive writes are disallowed
     */
    record ArchiveLocation(Path path, boolean readOnly) {}

    /**
     * Decodes the ordered paths in the recent catalog history.
     *
     * @return the ordered paths in the recent catalog history
     * @throws IOException if the recent-database list is malformed or cannot be read
     */
    List<Path> paths() throws IOException {
        return paths(read());
    }

    /**
     * Reads the per-user settings document, supplying defaults for a missing file.
     *
     * @return the per-user settings document, supplying defaults for a missing file
     * @throws IOException if the settings file cannot be read as a valid JSON configuration
     */
    JsonObject read() throws IOException {
        if (Files.notExists(file)) return new JsonObject();
        try {
            return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (RuntimeException invalid) {
            throw new IOException("Ungültige Konfiguration in " + file, invalid);
        }
    }

    /**
     * Decodes the ordered paths in the recent catalog history.
     *
     * @param settings configuration values used for the operation
     * @return the ordered paths in the recent catalog history
     * @throws IOException if the recent-database list is malformed or cannot be read
     */
    private static List<Path> paths(JsonObject settings) throws IOException {
        var result = new ArrayList<Path>();
        try {
            if (settings.has("recentDatabases")) {
                for (var entry : settings.getAsJsonArray("recentDatabases")) {
                    var path = Path.of(entry.getAsString());
                    if (path.isAbsolute() && !result.contains(path)) result.add(path);
                }
            }
        } catch (RuntimeException invalid) {
            throw new IOException("Ungültige Datenbankliste in der Benutzerkonfiguration.", invalid);
        }
        return result;
    }

    /**
     * Resolves the catalog path before recording it in recent history.
     *
     * @param database SQLite catalog or index backing the operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    void remember(Path database) throws IOException {
        Path canonical = database.toRealPath();
        update(settings -> {
            var history = paths(settings);
            if (!history.isEmpty() && history.getFirst().equals(canonical)) return false;
            history.remove(canonical);
            history.addFirst(canonical);
            var entries = new JsonArray();
            history.stream().limit(10).map(Path::toString).forEach(entries::add);
            settings.add("recentDatabases", entries);
            return true;
        });
    }

    /**
     * Reads recent archive locations together with their saved access modes.
     *
     * @return recent archive locations together with their saved access modes
     * @throws IOException if the recent archive locations or access modes cannot be read
     */
    synchronized List<ArchiveLocation> archives() throws IOException {
        return recentLocations = List.copyOf(archives(read()));
    }

    /**
     * Reads recent archive locations together with their saved access modes.
     *
     * @param settings configuration values used for the operation
     * @return recent archive locations together with their saved access modes
     * @throws IOException if the recent archive locations or access modes cannot be read
     */
    private static List<ArchiveLocation> archives(JsonObject settings) throws IOException {
        var result = new ArrayList<ArchiveLocation>();
        if (!settings.has("recentArchives")) {
            return result;
        }
        try {
            for (var entry : settings.getAsJsonArray("recentArchives")) {
                var value = entry.getAsJsonObject();
                var path = Path.of(value.get("path").getAsString());
                if (path.isAbsolute() && result.stream().noneMatch(location -> location.path().equals(path))) {
                    result.add(new ArchiveLocation(path, value.get("readOnly").getAsBoolean()));
                }
            }
        } catch (RuntimeException invalid) {
            throw new IOException("Ungültige Archivliste in der Benutzerkonfiguration.", invalid);
        }
        return result;
    }

    /**
     * Persists a successfully opened archive and its access mode in recent history.
     *
     * @param directory filesystem directory on which the operation acts
     * @param readOnly whether archive writes are disallowed
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    synchronized void rememberArchive(Path directory, boolean readOnly) throws IOException {
        var recent = new ArchiveLocation(directory.toRealPath(), readOnly);
        update(settings -> {
            var history = archives(settings);
            if (!history.isEmpty() && history.getFirst().equals(recent)) {
                return false;
            }
            history.removeIf(location -> location.path().equals(recent.path()));
            history.addFirst(recent);
            var entries = new JsonArray();
            history.stream().limit(10).forEach(location -> {
                var entry = new JsonObject();
                entry.addProperty("path", location.path().toString());
                entry.addProperty("readOnly", location.readOnly());
                entries.add(entry);
            });
            settings.add("recentArchives", entries);
            return true;
        });
        archives();
    }

    /**
     * Reads the user's saved interface language preference.
     *
     * @return the user's saved interface language preference
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    java.util.Locale language() throws IOException {
        var value = read().get("language");
        return value == null || !value.isJsonPrimitive() ? null : java.util.Locale.forLanguageTag(value.getAsString());
    }

    /**
     * User-level preferences shared by open archive windows.
     *
     * @param hiddenFiles regular expression for hidden file names
     * @param numericFileNames whether filename counters sort by value
     */
    record FilePreferences(String hiddenFiles, boolean numericFileNames) {}

    /**
     * Reads both file preferences from the same settings snapshot.
     *
     * @return saved preferences, defaulting to the original text order
     * @throws IOException if the configuration cannot be read
     */
    FilePreferences filePreferences() throws IOException {
        var settings = read();
        var hidden = settings.get("hiddenFiles");
        var numeric = settings.get("numericFileNames");
        return new FilePreferences(hidden != null && hidden.isJsonPrimitive() && hidden.getAsJsonPrimitive().isString()
                ? hidden.getAsString() : DEFAULT_HIDDEN_FILES,
                numeric != null && numeric.isJsonPrimitive() && numeric.getAsBoolean());
    }

    /**
     * Persists visibility and sort preferences in a single settings update.
     *
     * @param preferences validated file preferences
     * @throws IOException if the configuration cannot be updated
     * @throws java.util.regex.PatternSyntaxException if the expression is invalid
     */
    void rememberFilePreferences(FilePreferences preferences) throws IOException {
        java.util.regex.Pattern.compile(preferences.hiddenFiles());
        update(settings -> {
            settings.addProperty("hiddenFiles", preferences.hiddenFiles());
            settings.addProperty("numericFileNames", preferences.numericFileNames());
            return true;
        });
    }

    /**
     * Persists the selected application language.
     *
     * @param locale locale used for user-visible messages
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    void rememberLanguage(java.util.Locale locale) throws IOException {
        update(settings -> {
            settings.addProperty("language", locale.toLanguageTag());
            return true;
        });
    }

    /** Updates the settings JSON and reports whether persistence is necessary. */
    @FunctionalInterface
    interface Change {
        /**
         * Applies a settings edit and indicates whether the file needs rewriting.
         *
         * @param settings configuration values used for the operation
         * @return true when the file needs rewriting
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        boolean apply(JsonObject settings) throws IOException;
    }

    /**
     * Serializes settings updates under a file lock and preserves unrelated properties.
     *
     * @param change edit to apply to the retained state
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    synchronized void update(Change change) throws IOException {
        Files.createDirectories(file.getParent());
        try (var channel = FileChannel.open(file.resolveSibling("config.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.lock()) {
            var settings = read();
            if (!change.apply(settings)) return;
            var tmp = Files.createTempFile(file.getParent(), "config-", ".tmp");
            try {
                Files.writeString(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(settings));
                try {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }
}
