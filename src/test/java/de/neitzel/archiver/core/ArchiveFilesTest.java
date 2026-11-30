package de.neitzel.archiver.core;

import de.neitzel.archiver.archive.MailAccounts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises archive files behavior using isolated fixtures. */
class ArchiveFilesTest {

    /** Creates the ArchiveFilesTest fixture. */
    ArchiveFilesTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Verifies that moving into an externally vacated path keeps both identities and their metadata.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void movingIntoAnExternallyVacatedPathKeepsBothIdentitiesAndTheirMetadata() throws Exception {
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("A.md"), "NeuerText");
        Files.writeString(root.resolve("Ziel/A.md"), "FruehererText");
        try (var archive = new LocalArchive(root, false)) {
            var before = archive.refresh();
            var previous = before.entries().stream().filter(e -> e.folder().equals("Ziel")).findFirst().orElseThrow();
            var incoming = before.entries().stream().filter(e -> e.folder().isEmpty()).findFirst().orElseThrow();
            archive.setTags(previous, List.of("Früher"));
            Files.delete(root.resolve(previous.path()));
            var after = archive.movePaths(List.of("A.md"), "Ziel");
            assertEquals(incoming.id(), after.entries().getFirst().id());
            assertEquals(previous.id(), after.pending().getFirst().id());
            assertEquals(List.of("Früher"), after.pending().getFirst().tags());
            assertTrue(archive.search("FruehererText").isEmpty());
            assertEquals(1, archive.search("NeuerText").size());
        }
    }

    /**
     * Verifies that moving whole folders preserves duplicate identities tags progress and search.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void movingWholeFoldersPreservesDuplicateIdentitiesTagsProgressAndSearch() throws Exception {
        Files.createDirectories(root.resolve("Quelle/Unterordner"));
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("Quelle/A.md"), "Suchwort Volltext");
        Files.writeString(root.resolve("Quelle/Unterordner/B.md"), "Suchwort Volltext");
        try (var archive = new LocalArchive(root, false)) {
            var before = archive.refresh();
            var original = before.entries().stream().filter(e -> e.name().equals("A.md")).findFirst().orElseThrow();
            archive.setTags(original, List.of("Wichtig"));
            archive.saveReadingPosition(original, "paragraph-2");
            var after = archive.movePaths(List.of("Quelle", "Quelle/A.md"), "Ziel");
            assertEquals(Set.of("Ziel/Quelle/A.md", "Ziel/Quelle/Unterordner/B.md"),
                    after.entries().stream().map(LocalArchive.Entry::path).collect(java.util.stream.Collectors.toSet()));
            var moved = after.entries().stream().filter(e -> e.id().equals(original.id())).findFirst().orElseThrow();
            assertEquals(List.of("Wichtig"), moved.tags());
            assertEquals("paragraph-2", moved.position());
            assertEquals(original.firstSeen(), moved.firstSeen());
            assertEquals(before.entries().stream().map(LocalArchive.Entry::id).collect(java.util.stream.Collectors.toSet()),
                    after.entries().stream().map(LocalArchive.Entry::id).collect(java.util.stream.Collectors.toSet()));
            assertEquals(2, archive.search("Suchwort").size());
            assertFalse(Files.exists(root.resolve("Quelle")));
            assertTrue(after.pending().isEmpty());
            archive.move(moved, "", "Umbenannt.md");
            assertEquals(Set.of(original.id()), archive.search("Umbenannt").keySet());
            assertTrue(archive.search("A.md").isEmpty());
        }
    }

    /**
     * Verifies that deletion removes catalog search and pending metadata for whole subtree.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void deletionRemovesCatalogSearchAndPendingMetadataForWholeSubtree() throws Exception {
        Files.createDirectory(root.resolve("Ordner"));
        Files.writeString(root.resolve("Ordner/A.md"), "WegfallenderSuchtext");
        Files.writeString(root.resolve("Bleibt.md"), "BleibenderSuchtext");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var after = archive.deletePaths(List.of("Ordner", "Ordner/A.md"));
            assertEquals(List.of("Bleibt.md"), after.entries().stream().map(LocalArchive.Entry::path).toList());
            assertTrue(archive.search("WegfallenderSuchtext").isEmpty());
            assertEquals(1, archive.search("BleibenderSuchtext").size());
            assertTrue(after.pending().isEmpty());
            assertFalse(Files.exists(root.resolve("Ordner")));
            try (var paths = Files.list(root)) {
                assertTrue(paths.noneMatch(p -> p.getFileName().toString().startsWith(".archiver-delete-")));
            }
        }
    }

    /**
     * Verifies that bound messages and their ancestors cannot move but offline messages can.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void boundMessagesAndTheirAncestorsCannotMoveButOfflineMessagesCan() throws Exception {
        Files.createDirectories(root.resolve("Konto/Inbox"));
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("Konto/Inbox/Mail.eml"), "Subject: Test\r\n\r\nMailtext");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            new MailAccounts(archive);
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); var sql = db.createStatement()) {
                sql.execute("INSERT INTO accounts(id,name,root,active) VALUES(1,'Konto','Konto','aktiv')");
                sql.execute("INSERT INTO remote_file VALUES(1,'aktiv','o','b','Inbox/Mail.eml','hash',1,'m',1,1)");
            }
            var snapshot = archive.refresh();
            assertFalse(snapshot.canMove("Konto"));
            assertFalse(snapshot.canMove("Konto/Inbox/Mail.eml"));
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("Konto"), "Ziel"));
            var mail = snapshot.entries().stream().filter(e -> e.extension().equals("eml")).findFirst().orElseThrow();
            assertThrows(java.io.IOException.class, () -> archive.move(mail, "Ziel", "Mail.eml"));
            assertTrue(Files.exists(root.resolve("Konto/Inbox/Mail.eml")));
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); var sql = db.createStatement()) {
                sql.execute("UPDATE remote_file SET present=-1");
            }
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("Konto"), "Ziel"));
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); var sql = db.createStatement()) {
                sql.execute("UPDATE accounts SET active='andere-verbindung'");
            }
            assertTrue(archive.refresh().canMove("Konto"), "Historical connections do not own active placements");
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); var sql = db.createStatement()) {
                sql.execute("UPDATE accounts SET active='aktiv'");
                sql.execute("UPDATE remote_file SET present=0");
            }
            assertTrue(archive.refresh().canMove("Konto"));
            archive.movePaths(List.of("Konto"), "Ziel");
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), true);
                 var sql = db.createStatement(); var rows = sql.executeQuery("SELECT root FROM accounts WHERE id=1")) {
                assertEquals("Ziel/Konto", rows.getString(1));
            }
            archive.deletePaths(List.of("Ziel/Konto"));
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), true);
                 var sql = db.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM accounts")) {
                assertEquals(1, rows.getInt(1), "Account settings stay recoverable in trash");
            }
        }
    }

    /**
     * Verifies that collisions invalid targets and rules never partially move a selection.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void collisionsInvalidTargetsAndRulesNeverPartiallyMoveASelection() throws Exception {
        Files.createDirectories(root.resolve("Quelle/Kind"));
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("A.md"), "A");
        Files.writeString(root.resolve("B.md"), "B");
        Files.writeString(root.resolve("Ziel/B.md"), "Belegt");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("A.md", "B.md"), "Ziel"));
            assertTrue(Files.exists(root.resolve("A.md")));
            assertFalse(Files.exists(root.resolve("Ziel/A.md")));
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("Quelle"), "Quelle/Kind"));
            assertThrows(java.io.IOException.class, () -> archive.deletePaths(List.of("")));
            assertThrows(java.io.IOException.class, () -> archive.deletePaths(List.of(LocalArchive.DATABASE_NAME)));
            Files.writeString(root.resolve("Ziel/.config"), "{\"base\":\"none\"}");
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("A.md"), "Ziel"));
            assertTrue(Files.exists(root.resolve("A.md")));
        }
    }

    /**
     * Verifies that index failure rolls back filesystem catalog and search.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void indexFailureRollsBackFilesystemCatalogAndSearch() throws Exception {
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("A.md"), "ErhaltenerSuchtext");
        try (var archive = new LocalArchive(root, false)) {
            var original = archive.refresh().entries().getFirst();
            var id = original.id();
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); var sql = db.createStatement()) {
                sql.execute("CREATE TRIGGER reject_index BEFORE DELETE ON entries BEGIN SELECT RAISE(ABORT,'test'); END");
                sql.execute("CREATE TRIGGER reject_index_update BEFORE UPDATE ON indexed_documents BEGIN SELECT RAISE(ABORT,'test'); END");
            }
            assertThrows(SQLException.class, () -> archive.move(original, "Ziel", "B.md"));
            assertThrows(SQLException.class, () -> archive.deletePaths(List.of("A.md")));
            assertTrue(Files.exists(root.resolve("A.md")));
            assertFalse(Files.exists(root.resolve("Ziel/B.md")));
            assertEquals("A.md", archive.cachedSnapshot().orElseThrow().entries().getFirst().path());
            assertEquals(Set.of(id), archive.search("ErhaltenerSuchtext").keySet());
            try (var paths = Files.list(root)) {
                assertTrue(paths.noneMatch(p -> p.getFileName().toString().startsWith(".archiver-delete-")));
            }
        }
    }
}
