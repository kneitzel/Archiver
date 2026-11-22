package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class HiddenFilesTest {
    @TempDir Path temp;

    @Test
    void persistsTheApplicationExpressionAndRejectsInvalidUpdates() throws Exception {
        var settingsPath = temp.resolve("config.json");
        var settings = new UserSettings(settingsPath);
        assertEquals(UserSettings.DEFAULT_HIDDEN_FILES, settings.hiddenFiles());
        settings.rememberHiddenFiles("");
        assertEquals("", new UserSettings(settingsPath).hiddenFiles());
        assertThrows(java.util.regex.PatternSyntaxException.class, () -> settings.rememberHiddenFiles("["));
        assertEquals("", settings.hiddenFiles());
    }

    @Test
    void combinesGlobalAndInheritedFolderExpressionsWithoutRemovingCatalogEntries() throws Exception {
        var root = Files.createDirectory(temp.resolve("Archiv"));
        var nested = Files.createDirectories(root.resolve("Fotos/Unterordner"));
        Files.writeString(nested.getParent().resolve(".config"), """
                {"hiddenFiles":"desktop[.]ini"}
                """);
        Files.writeString(nested.resolve("desktop.ini"), "");
        Files.writeString(root.resolve("desktop.ini"), "");
        Files.writeString(nested.resolve(".DS_Store"), "");
        Files.writeString(nested.resolve("sichtbar.md"), "sichtbar");
        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.refresh();
            var hidden = HiddenFiles.entries(snapshot, UserSettings.DEFAULT_HIDDEN_FILES);
            assertEquals(Set.of("Fotos/Unterordner/desktop.ini", "Fotos/Unterordner/.DS_Store"),
                    snapshot.entries().stream().filter(entry -> hidden.contains(entry.id()))
                            .map(LocalArchive.Entry::path).collect(Collectors.toSet()));
            assertEquals(4, snapshot.entries().size());
            assertEquals(1, HiddenFiles.entries(snapshot, "").size());
        }
    }
}
