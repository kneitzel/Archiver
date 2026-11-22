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

public record FolderRules(boolean mail, String description, Base base, Set<String> add,
                          Set<String> remove, String hiddenFiles) {
    static final String FILE_NAME = ".config";
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT)
            .setPrettyPrinting().serializeNulls().create();

    public enum Base {
        INHERIT, ALL, NONE
    }

    public FolderRules {
        Objects.requireNonNull(description);
        Objects.requireNonNull(base);
        add = normalize(add);
        remove = normalize(remove);
        Objects.requireNonNull(hiddenFiles);
        java.util.regex.Pattern.compile(hiddenFiles);
    }

    public FolderRules(boolean mail, String description, Base base, Set<String> add, Set<String> remove) {
        this(mail, description, base, add, remove, "");
    }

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

    static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    record Effective(boolean all, Set<String> exceptions, boolean mail) {
        static final Effective ROOT = new Effective(true, Set.of(), false);

        boolean allows(String extension) {
            return all != exceptions.contains(extension);
        }
    }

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

    static String string(JsonObject data, String key, String fallback) {
        if (!data.has(key)) {
            return fallback;
        }
        if (data.get(key) instanceof JsonPrimitive value && value.isString()) {
            return value.getAsString();
        }
        throw new IllegalArgumentException(key + " muss eine Zeichenkette sein.");
    }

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
