package de.neitzel.archiver.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises user settings behavior using isolated fixtures. */
class UserSettingsTest {

    /** Creates the UserSettingsTest fixture. */
    UserSettingsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temp;

    /**
     * Verifies that the user settings remembers successful opens across sessions and deduplicates aliases.
     *
     * @throws IOException if the fixture cannot read or write its test data
     */
    @Test void remembersSuccessfulOpensAcrossSessionsAndDeduplicatesAliases() throws IOException {
        var config = temp.resolve("settings/config.json");
        var history = new UserSettings(config);
        assertTrue(history.paths().isEmpty());
        for (int i = 0; i < 12; i++) history.remember(Files.createFile(temp.resolve(i + ".sqlite")));
        var alias = Files.createSymbolicLink(temp.resolve("alias"), temp.resolve("3.sqlite"));
        history.remember(alias);
        var reopened = new UserSettings(config).paths();
        assertEquals(10, reopened.size());
        assertEquals(temp.resolve("3.sqlite").toRealPath(), reopened.getFirst());
        assertEquals(temp.resolve("11.sqlite").toRealPath(), reopened.get(1));
        Files.delete(alias.toRealPath());
        assertFalse(Files.isRegularFile(new UserSettings(config).paths().getFirst()));
    }

    /**
     * Verifies that the user settings leaves invalid settings intact.
     *
     * @throws IOException if the fixture cannot read or write its test data
     */
    @Test void leavesInvalidSettingsIntact() throws IOException {
        var config = Files.writeString(temp.resolve("config.json"), "{broken");
        var history = new UserSettings(config);
        var db = Files.createFile(temp.resolve("archive.sqlite"));
        assertThrows(IOException.class, () -> history.remember(db));
        assertEquals("{broken", Files.readString(config));
    }

    /**
     * Verifies that the user settings remembers archive directories in order and preserves open mode and other settings.
     *
     * @throws IOException if the fixture cannot read or write its test data
     */
    @Test void remembersArchiveDirectoriesInOrderAndPreservesOpenModeAndOtherSettings() throws IOException {
        var config = temp.resolve("config.json");
        var settings = new UserSettings(config);
        var legacy = Files.createFile(temp.resolve("legacy.sqlite"));
        settings.remember(legacy);
        settings.rememberLanguage(java.util.Locale.ENGLISH);
        for (int i = 0; i < 12; i++) {
            settings.rememberArchive(Files.createDirectory(temp.resolve("Archiv " + i)), false);
        }
        var directory = temp.resolve("Archiv 3").toRealPath();
        var alias = Files.createSymbolicLink(temp.resolve("Alias"), directory);
        settings.rememberArchive(alias, true);
        var current = new UserSettings(config);
        assertEquals(10, current.archives().size());
        assertEquals(new UserSettings.ArchiveLocation(directory, true), current.archives().getFirst());
        assertEquals(temp.resolve("Archiv 11").toRealPath(), current.archives().get(1).path());
        assertEquals(legacy.toRealPath(), current.paths().getFirst());
        assertEquals(java.util.Locale.ENGLISH, current.language());
        current.rememberArchive(directory, false);
        assertFalse(current.archives().getFirst().readOnly());
    }
}
