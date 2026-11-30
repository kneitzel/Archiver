package de.neitzel.archiver.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises incremental file actions behavior using isolated fixtures. */
class IncrementalFileActionsTest {

    /** Creates the IncrementalFileActionsTest fixture. */
    IncrementalFileActionsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Verifies that deleting and moving do not read unrelated directories or reindex changed unrelated files.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void deletingAndMovingDoNotReadUnrelatedDirectoriesOrReindexChangedUnrelatedFiles() throws Exception {
        Files.createDirectory(root.resolve("Unbeteiligt"));
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("Unbeteiligt/Notiz.md"), "UnbeteiligterAlttext");
        Files.writeString(root.resolve("Weg.md"), "EntfernterSuchtext");
        Files.writeString(root.resolve("Umzug.md"), "VerschobenerSuchtext");
        try (var archive = new LocalArchive(root, false)) {
            var original = archive.refresh().entries().stream()
                    .filter(e -> e.path().equals("Unbeteiligt/Notiz.md")).findFirst().orElseThrow();
            Files.writeString(root.resolve("Unbeteiligt/Notiz.md"), "UnbeteiligterNeutext");
            Files.writeString(root.resolve("Unbeteiligt/.config"), "ungültiges JSON");
            archive.deletePaths(List.of("Weg.md"));
            var after = archive.movePaths(List.of("Umzug.md"), "Ziel");
            assertTrue(archive.search("EntfernterSuchtext").isEmpty());
            assertEquals(1, archive.search("VerschobenerSuchtext").size());
            assertEquals(Set.of(original.id()), archive.search("UnbeteiligterAlttext").keySet());
            assertTrue(archive.search("UnbeteiligterNeutext").isEmpty());
            assertEquals(original, after.entries().stream().filter(e -> e.id().equals(original.id())).findFirst().orElseThrow());
            Files.delete(root.resolve("Unbeteiligt/.config"));
            archive.refresh();
            assertEquals(1, archive.search("UnbeteiligterNeutext").size(), "Explicit refresh still reconciles external changes");
        }
    }

    /**
     * Verifies that folder moves update empty directories and index only new files inside the moved tree.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void folderMovesUpdateEmptyDirectoriesAndIndexOnlyNewFilesInsideTheMovedTree() throws Exception {
        Files.createDirectories(root.resolve("Quelle/Leer"));
        Files.writeString(root.resolve("Quelle/Alt.md"), "VorhandenerText");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            Files.createDirectories(root.resolve("NeuesZiel/Unterordner"));
            Files.writeString(root.resolve("Quelle/Neu.md"), "NeuImVerschobenenOrdner");
            var moved = archive.movePaths(List.of("Quelle"), "NeuesZiel/Unterordner");
            assertTrue(moved.folders().stream().anyMatch(f -> f.path().equals("NeuesZiel/Unterordner/Quelle/Leer")));
            assertTrue(moved.folders().stream().anyMatch(f -> f.path().equals("NeuesZiel")));
            assertTrue(moved.folders().stream().noneMatch(f -> f.path().equals("Quelle") || f.path().startsWith("Quelle/")));
            assertEquals(1, archive.search("NeuImVerschobenenOrdner").size());
            assertEquals(1, archive.search("VorhandenerText").size());
            var deleted = archive.deletePaths(List.of("NeuesZiel/Unterordner/Quelle"));
            assertTrue(deleted.entries().isEmpty());
            assertTrue(deleted.folders().stream().noneMatch(f -> f.path().startsWith("NeuesZiel/Unterordner/Quelle")));
            assertTrue(archive.search("VorhandenerText").isEmpty());
        }
    }

    /**
     * Verifies that renaming preserves content fragments and only changes the filename in search.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void renamingPreservesContentFragmentsAndOnlyChangesTheFilenameInSearch() throws Exception {
        Files.writeString(root.resolve("AlterName.md"), "# Überschrift\n\nDateiinhalt mit AlterName im Text");
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var previous = archive.search("Dateiinhalt").get(entry.id());
            archive.move(entry, "", "NeuerName-😀.md");
            var renamed = archive.cachedSnapshot().orElseThrow().entries().getFirst();
            assertEquals(entry.id(), renamed.id());
            assertEquals(previous.places(), archive.search("Dateiinhalt").get(entry.id()).places());
            assertEquals(Set.of(entry.id()), archive.search("NeuerName").keySet());
            assertEquals(Set.of(entry.id()), archive.search("AlterName").keySet(), "Same word in content is preserved");
            archive.move(renamed, "", "DritterName.md");
            assertTrue(archive.search("NeuerName").isEmpty());
            assertEquals(Set.of(entry.id()), archive.search("DritterName").keySet());
            try (var reopened = new LocalArchive(root, false)) {
                assertEquals("DritterName.md", reopened.cachedSnapshot().orElseThrow().entries().getFirst().path());
                assertEquals(Set.of(entry.id()), reopened.search("Dateiinhalt").keySet());
            }
        }
    }

    /**
     * Verifies that upgrades an existing index without reading original files and keeps its row lookup consistent.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void upgradesAnExistingIndexWithoutReadingOriginalFilesAndKeepsItsRowLookupConsistent() throws Exception {
        Files.createDirectory(root.resolve("Unbeteiligt"));
        Files.writeString(root.resolve("Unbeteiligt/A.md"), "ErhaltenerSuchtext");
        Files.writeString(root.resolve("Weg.md"), "EntfernterSuchtext");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); var sql = db.createStatement()) {
                sql.execute("DROP TABLE document_rows");
                sql.execute("DROP INDEX entries_path");
                sql.execute("PRAGMA user_version=5");
            }
            Files.writeString(root.resolve("Unbeteiligt/.config"), "ungültiges JSON");
            archive.deletePaths(List.of("Weg.md"));
            assertEquals(1, archive.search("ErhaltenerSuchtext").size());
            assertTrue(archive.search("EntfernterSuchtext").isEmpty());
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), true); var sql = db.createStatement()) {
                try (var rows = sql.executeQuery("SELECT count(*) FROM document_text t LEFT JOIN document_rows r ON r.text_rowid=t.rowid WHERE r.text_rowid IS NULL OR r.id<>t.id")) {
                    assertEquals(0, rows.getInt(1));
                }
                try (var rows = sql.executeQuery("SELECT count(*) FROM document_rows r LEFT JOIN document_text t ON t.rowid=r.text_rowid WHERE t.rowid IS NULL")) {
                    assertEquals(0, rows.getInt(1));
                }
            }
        }
    }
}
