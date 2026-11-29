package de.neitzel.archiver.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Loads folder-local policy and resolves effective allowed file types, mail placement and visibility rules.
 *
 * @param mail whether this folder is designated for email storage
 * @param description human-readable folder or entry description
 * @param base inherited starting policy
 * @param add extensions enabled in addition to the inherited file types
 * @param remove extensions excluded from the inherited file types
 * @param hiddenFiles visibility expression for folder entries
 */
public record FolderRules(boolean mail, String description, Base base, Set<String> add,
                          Set<String> remove, String hiddenFiles) {
    /** Reserved filename used by folder rules in the archive. */
    static final String FILE_NAME = ".config";
    /** JSON codec used for the persisted or exchanged archive data. */
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT)
            .setPrettyPrinting().serializeNulls().create();

    /** Selection of inherited, unrestricted or explicit folder file-type policy. */
    public enum Base {
        /** Inherit option in the base selection. */
        INHERIT,
        /** All option in the base selection. */
        ALL,
        /** None option in the base selection. */
        NONE
    }

    /**
     * Initializes the folder rules with the supplied mail.
     *
     * @param mail mail account, message or metadata involved in the operation
     * @param description human-readable folder or entry description
     * @param base inherited starting policy
     * @param add whether to add the tag instead of removing it
     * @param remove callback or selection for removing the item
     * @param hiddenFiles visibility expression for folder entries
     */
    public FolderRules {
        Objects.requireNonNull(description);
        Objects.requireNonNull(base);
        add = normalize(add);
        remove = normalize(remove);
        Objects.requireNonNull(hiddenFiles);
        java.util.regex.Pattern.compile(hiddenFiles);
    }

    /**
     * Initializes the folder rules with the supplied mail.
     *
     * @param mail whether this folder is designated for email storage
     * @param description human-readable folder or entry description
     * @param base inherited starting policy
     * @param add extensions enabled in addition to the inherited file types
     * @param remove extensions excluded from the inherited file types
     */
    public FolderRules(boolean mail, String description, Base base, Set<String> add, Set<String> remove) {
        this(mail, description, base, add, remove, "");
    }

    /**
     * Reads this folder's local policy from its metadata file.
     *
     * @param folder local directory selected for this archive operation
     * @return this folder's local policy from its metadata file
     * @throws IOException if folder metadata cannot be read or contains invalid rule definitions
     */
    static FolderRules read(Path folder) throws IOException {
        var file = folder.resolve(FILE_NAME);
        try {
            var data = readJson(file);
            return new FolderRules(switch (string(data, "type", "general")) {
                case "general" -> false;
                case "mail" -> true;
                default -> throw new IllegalArgumentException("Unbekannter Ordnertyp.");
            }, string(data, "description", ""),
                    Base.valueOf(string(data, "base", "inherit").toUpperCase(Locale.ROOT)),
                    formats(data, "add"), formats(data, "remove"), string(data, "hiddenFiles", ""));
        } catch (RuntimeException e) {
            throw new IOException("Ungültige Ordnerregeln in " + file + ": " + e.getMessage(), e);
        }
    }

    /**
     * Updates the managed rule properties while retaining unrelated folder metadata.
     *
     * @param folder local directory selected for this archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    void write(Path folder) throws IOException {
        var file = folder.resolve(FILE_NAME);
        var data = readJson(file);
        data.addProperty("type", mail ? "mail" : "general");
        data.addProperty("description", description);
        data.addProperty("base", base.name().toLowerCase(Locale.ROOT));
        data.add("add", JSON.toJsonTree(new TreeSet<>(add)));
        data.add("remove", JSON.toJsonTree(new TreeSet<>(remove)));
        if (hiddenFiles.isEmpty()) data.remove("hiddenFiles");
        else data.addProperty("hiddenFiles", hiddenFiles);
        writeJson(folder, data);
    }

    /**
     * Serializes folder-local rules to the archive configuration.
     *
     * @param folder local directory selected for this archive operation
     * @param data serialized values or bytes to decode
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static void writeJson(Path folder, JsonObject data) throws IOException {
        var file = folder.resolve(FILE_NAME);
        var temporary = Files.createTempFile(folder, ".archiver-rules-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(data) + System.lineSeparator());
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Computes the effective rules after applying this folder's local overrides.
     *
     * @param parent effective rules inherited from the parent folder
     * @return file-type and mail rules after applying this folder's overrides
     */
    Effective applyTo(Effective parent) {
        boolean all = switch (base) {
            case INHERIT -> parent.all();
            case ALL -> true;
            case NONE -> false;
        };
        var exceptions = new HashSet<String>();
        if (base == Base.INHERIT) {
            exceptions.addAll(parent.exceptions());
        }
        if (all) {
            exceptions.removeAll(add);
            exceptions.addAll(remove);
        } else {
            exceptions.addAll(add);
            exceptions.removeAll(remove);
        }
        var result = new Effective(all, Set.copyOf(exceptions), mail || parent.mail());
        if (result.mail()) {
            return new Effective(false, result.allows("eml") ? Set.of("eml") : Set.of(), true);
        }
        return result;
    }

    /**
     * Extracts the lowercase extension from the last filename suffix.
     *
     * @param filename name used for storage or export
     * @return the lowercase extension from the last filename suffix
     */
    static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    /**
     * Resolved file-type policy and mail flag after combining inherited and local rules.
     *
     * @param all whether all entries in the scope participate
     * @param exceptions file extensions that override the default policy
     * @param mail whether this folder is designated for email storage
     */
    record Effective(boolean all, Set<String> exceptions, boolean mail) {
        /** Root option in the effective selection. */
        static final Effective ROOT = new Effective(true, Set.of(), false);

        /**
         * Checks whether the effective policy admits the given extension.
         *
         * @param extension filename extension used for format and policy checks
         * @return true when the extension is permitted
         */
        boolean allows(String extension) {
            return all != exceptions.contains(extension);
        }
    }

    /**
     * Parses the JSON representation of the folder policy.
     *
     * @param file file accessed by the operation
     * @return serialized values or bytes to decode
     * @throws IOException if the metadata file is not a regular JSON object or cannot be read
     */
    static JsonObject readJson(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            return new JsonObject();
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Keine reguläre Konfigurationsdatei: " + file);
        }
        try (var reader = new InputStreamReader(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS),
                StandardCharsets.UTF_8)) {
            var data = JSON.fromJson(reader, JsonObject.class);
            if (data == null) {
                throw new IOException("Die Konfiguration muss ein JSON-Objekt sein: " + file);
            }
            return data;
        }
    }

    /**
     * Reads a string policy value or uses its fallback when the key is absent.
     *
     * @param data serialized values or bytes to decode
     * @param key lookup key within the current collection or archive
     * @param fallback value used when the requested setting is absent
     * @return value used when the requested setting is absent
     */
    static String string(JsonObject data, String key, String fallback) {
        if (!data.has(key)) {
            return fallback;
        }
        if (data.get(key) instanceof JsonPrimitive value && value.isString()) {
            return value.getAsString();
        }
        throw new IllegalArgumentException(key + " muss eine Zeichenkette sein.");
    }

    /**
     * Reads the permitted or excluded extension set from a JSON array.
     *
     * @param data serialized values or bytes to decode
     * @param key lookup key within the current collection or archive
     * @return the permitted or excluded extension set from a JSON array
     */
    private static Set<String> formats(JsonObject data, String key) {
        if (!data.has(key)) {
            return Set.of();
        }
        if (!data.get(key).isJsonArray()) {
            throw new IllegalArgumentException(key + " muss eine Liste sein.");
        }
        var result = new HashSet<String>();
        for (var item : data.getAsJsonArray(key)) {
            if (!(item instanceof JsonPrimitive value) || !value.isString()) {
                throw new IllegalArgumentException(key + " darf nur Dateiendungen enthalten.");
            }
            result.add(value.getAsString());
        }
        return result;
    }

    /**
     * Canonicalizes the supplied extensions for case-insensitive policy checks.
     *
     * @param formats permitted document extensions at the destination
     * @return distinct matching values
     */
    private static Set<String> normalize(Set<String> formats) {
        var result = new HashSet<String>();
        for (var value : formats) {
            String format = value.strip().toLowerCase(Locale.ROOT);
            if (format.startsWith(".")) {
                format = format.substring(1);
            }
            if (!format.matches("[a-z0-9][a-z0-9_+-]*")) {
                throw new IllegalArgumentException("Ungültige Dateiendung: " + value);
            }
            result.add(format);
        }
        return Set.copyOf(result);
    }
}
