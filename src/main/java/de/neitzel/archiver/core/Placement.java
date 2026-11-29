package de.neitzel.archiver.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Resolves placement inside the archive and finds an available filename under destination constraints. */
final class Placement {
    /** Windows reserved used by placement. */
    private static final Set<String> WINDOWS_RESERVED = Set.of("CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    /**
     * Validated archive directory with the rules used to choose and check an imported filename.
     *
     * @param directory filesystem directory on which the operation acts
     * @param formats permitted document extensions at the destination
     * @param names ordered names or patterns considered by the operation
     */
    record Destination(Path directory, FolderRules.Effective formats, List<NamingRules.Rule> names) {}

    /**
     * Resolves the destination folder inside the archive and gathers its placement constraints.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param relative path relative to the archive root
     * @param loadNames whether to load inherited filename rules while resolving placement
     * @return validated target folder and its effective placement rules
     * @throws IOException if the path escapes the archive, targets internal storage or is not a real directory
     */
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

    /**
     * Applies the matched naming rule and retains the original file suffix.
     *
     * @param original original filename or entry before transformation
     * @param match matched rule or search expression
     * @return name used to register, select or present the item
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static String suggestedName(String original, NamingRules.Match match) throws IOException {
        var name = match.name().isEmpty() ? original : match.name() + suffix(original);
        checkedName(name);
        return name;
    }

    /**
     * Resolves a destination file and rejects invalid or reserved archive names.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param folder local directory selected for this archive operation
     * @param name name used to register, select or present the item
     * @return validated absolute target for placement inside the selected archive folder
     * @throws IOException if the destination name is invalid, reserved or outside an eligible archive folder
     */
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

    /**
     * Rejects blank, reserved or otherwise invalid destination names.
     *
     * @param name name used to register, select or present the item
     * @throws IOException if the name is empty, unsafe or reserved on a supported filesystem
     */
    static void checkedName(String name) throws IOException {
        if (name.isBlank() || name.equals(".") || name.equals("..") || name.endsWith(".")
                || !name.equals(name.strip()) || name.codePoints().anyMatch(c -> c < 32 || "/\\<>:\"|?*".indexOf(c) >= 0)
                || WINDOWS_RESERVED.contains(name.split("\\.", 2)[0].toUpperCase(Locale.ROOT))) {
            throw new IOException("Ungültiger Dateiname oder Pfadbestandteil: " + name);
        }
    }

    /**
     * Finds a collision-free filename while preserving the originally requested extension.
     *
     * @param folder local directory selected for this archive operation
     * @param name name used to register, select or present the item
     * @return name used to register, select or present the item
     */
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

    /**
     * Returns the filename without its final extension.
     *
     * @param name name used to register, select or present the item
     * @return the filename without its final extension
     */
    static String stem(String name) {
        return name.substring(0, name.length() - suffix(name).length());
    }

    /**
     * Returns the final extension including the dot, or an empty string.
     *
     * @param name name used to register, select or present the item
     * @return the final extension including the dot, or an empty string
     */
    private static String suffix(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot) : "";
    }

    /** Restricts construction to the static operations on this type. */
    private Placement() {}
}
