package de.neitzel.archiver.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class Placement {
    private static final Set<String> WINDOWS_RESERVED = Set.of("CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    record Destination(Path directory, FolderRules.Effective formats, List<NamingRules.Rule> names) {}

    static Destination destination(Path root, String relative, boolean loadNames) throws IOException {
        var directory = root.resolve(relative).normalize();
        if (Path.of(relative).isAbsolute() || !directory.startsWith(root) || TrashStore.internal(root, directory)
                || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.equals(directory.toRealPath())) {
            throw new IOException("Zielordner fehlt oder liegt außerhalb des Archivs: " + relative);
        }
        var current = root;
        var formats = FolderRules.read(root).applyTo(FolderRules.Effective.ROOT);
        List<NamingRules.Rule> names = loadNames ? NamingRules.read(root, List.of()) : List.of();
        if (!directory.equals(root)) {
            for (var part : root.relativize(directory)) {
                current = current.resolve(part);
                formats = FolderRules.read(current).applyTo(formats);
                if (loadNames) {
                    names = NamingRules.read(current, names);
                }
            }
        }
        return new Destination(directory, formats, names);
    }

    static String suggestedName(String original, NamingRules.Match match) throws IOException {
        var name = match.name().isEmpty() ? original : match.name() + suffix(original);
        checkedName(name);
        return name;
    }

    static Path file(Path root, Path folder, String name) throws IOException {
        checkedName(name);
        if (name.equalsIgnoreCase(FolderRules.FILE_NAME)
                || name.startsWith(".archiver-import-") || name.startsWith(".archiver-rules-")
                || name.startsWith(".archiver-delete-")
                || (folder.equals(root) && (LocalArchive.isCatalogFile(name) || name.equalsIgnoreCase(TrashStore.DIRECTORY)))) {
            throw new IOException("Der Dateiname ist für Archiver reserviert: " + name);
        }
        return folder.resolve(name);
    }

    static void checkedName(String name) throws IOException {
        if (name.isBlank() || name.equals(".") || name.equals("..") || name.endsWith(".")
                || !name.equals(name.strip()) || name.codePoints().anyMatch(c -> c < 32 || "/\\<>:\"|?*".indexOf(c) >= 0)
                || WINDOWS_RESERVED.contains(name.split("\\.", 2)[0].toUpperCase(Locale.ROOT))) {
            throw new IOException("Ungültiger Dateiname oder Pfadbestandteil: " + name);
        }
    }

    static String availableName(Path folder, String name) {
        if (Files.notExists(folder.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
            return name;
        }
        var stem = stem(name);
        var suffix = suffix(name);
        for (int index = 2; index > 0; index++) {
            var candidate = stem + " (" + index + ")" + suffix;
            if (!Files.exists(folder.resolve(candidate), LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Kein freier Dateiname gefunden.");
    }

    static String stem(String name) {
        return name.substring(0, name.length() - suffix(name).length());
    }

    private static String suffix(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot) : "";
    }

    private Placement() {}
}
