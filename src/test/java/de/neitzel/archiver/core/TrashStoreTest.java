package de.neitzel.archiver.core;

import de.neitzel.archiver.archive.MailAccounts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TrashStoreTest {
    @TempDir Path root;

    @Test void permanentlyDeletingASelectionLeavesOtherTrashEntriesAndTheirSearchDataIntact() throws Exception {
        Files.writeString(root.resolve("A.md"), "ErsterPapierkorbtext");
        Files.writeString(root.resolve("B.md"), "ZweiterPapierkorbtext");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var snapshot = archive.deletePaths(List.of("A.md", "B.md"));
            var selected = snapshot.trashItems().stream().filter(item -> item.originalPath().equals("A.md")).findFirst().orElseThrow();
            var other = snapshot.trashItems().stream().filter(item -> item.originalPath().equals("B.md")).findFirst().orElseThrow();
            var after = archive.purgeTrash(List.of(selected.id()));
            assertEquals(List.of(other.id()), after.trashItems().stream().map(LocalArchive.TrashItem::id).toList());
            assertFalse(Files.exists(root.resolve(selected.storagePath())));
            assertTrue(Files.exists(root.resolve(other.storagePath())));
            assertTrue(archive.search("ErsterPapierkorbtext", true).isEmpty());
            assertEquals(1, archive.search("ZweiterPapierkorbtext", true).size());
            assertThrows(java.io.IOException.class, () -> archive.purgeTrash(List.of()));
        }
    }

    @Test void duplicateNamesRetainIdentityMetadataOriginalLocationsAndSearchAcrossRestart() throws Exception {
        Files.createDirectory(root.resolve("A")); Files.createDirectory(root.resolve("B"));
        Files.writeString(root.resolve("A/Notiz.md"), "ErsterSuchtext");
        Files.writeString(root.resolve("B/Notiz.md"), "ZweiterSuchtext");
        String id;
        try (var archive = new LocalArchive(root, false)) {
            var original = archive.refresh().entries().stream().filter(e -> e.folder().equals("A")).findFirst().orElseThrow();
            id = original.id();
            archive.setTags(original, List.of("Wichtig"));
            archive.saveReadingPosition(original, "Absatz-3");
            var trashed = archive.deletePaths(List.of("A/Notiz.md", "B/Notiz.md"));
            assertTrue(trashed.entries().isEmpty());
            assertEquals(2, trashed.trashItems().size());
            assertEquals(2, trashed.deletedEntries().size());
            assertEquals(2, trashed.deletedEntries().stream().map(LocalArchive.Entry::path).distinct().count());
            assertTrue(archive.search("ErsterSuchtext").isEmpty());
            assertEquals(Set.of(id), archive.search("ErsterSuchtext", true).keySet());
            var file = trashed.deletedEntries().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
            assertEquals("A/Notiz.md", LocalArchive.originalPath(file));
            assertEquals("ErsterSuchtext", Files.readString(archive.documentPath(file)));
            assertEquals(List.of("Wichtig"), file.tags());
            assertEquals("Absatz-3", file.position());
            var rescanned = archive.refresh();
            assertTrue(rescanned.entries().isEmpty());
            assertTrue(rescanned.folders().stream().noneMatch(f -> f.path().startsWith(".Trash")));
            archive.rebuildSearchIndex();
            assertEquals(Set.of(id), archive.search("ErsterSuchtext", true).keySet());
        }
        try (var archive = new LocalArchive(root, false)) {
            var snapshot = archive.cachedSnapshot().orElseThrow();
            var item = snapshot.trashItems().stream().filter(i -> i.originalPath().equals("A/Notiz.md")).findFirst().orElseThrow();
            var restored = archive.restoreTrash(item.id(), "A", "Wiederhergestellt.md");
            assertEquals(id, restored.entries().getFirst().id());
            assertEquals(List.of("Wichtig"), restored.entries().getFirst().tags());
            assertEquals("Absatz-3", restored.entries().getFirst().position());
            assertEquals(Set.of(id), archive.search("Wiederhergestellt").keySet());
            assertEquals(1, restored.trashItems().size());
            archive.emptyTrash();
            assertTrue(archive.search("ZweiterSuchtext", true).isEmpty());
            assertEquals(Set.of(id), archive.search("ErsterSuchtext").keySet());
        }
    }

    @Test void restoresWholeFoldersIncludingEmptyChildrenAndNeverOverwritesCollisions() throws Exception {
        Files.createDirectories(root.resolve("Ordner/Leer"));
        Files.writeString(root.resolve("Ordner/A.md"), "SuchbarerInhalt");
        try (var archive = new LocalArchive(root, false)) {
            var id = archive.refresh().entries().getFirst().id();
            var item = archive.deletePaths(List.of("Ordner", "Ordner/A.md")).trashItems().getFirst();
            Files.createDirectory(root.resolve("Ordner"));
            assertThrows(FileAlreadyExistsException.class, () -> archive.restoreTrash(item.id(), "", "Ordner"));
            assertEquals("Ordner (2)", archive.availableRestoreName(item, ""));
            var restored = archive.restoreTrash(item.id(), "", "Ordner (2)");
            assertTrue(Files.isDirectory(root.resolve("Ordner (2)/Leer")));
            assertEquals(id, restored.entries().getFirst().id());
            assertEquals("Ordner (2)/A.md", restored.entries().getFirst().path());
            assertEquals(Set.of(id), archive.search("SuchbarerInhalt").keySet());
        }
    }

    @Test void activeServerMembershipBlocksBothFilesAndAncestorsBeforeAnyBatchChanges() throws Exception {
        Files.createDirectories(root.resolve("Konto/Inbox"));
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("Konto/Inbox/Mail.eml"), "Subject: Live\r\n\r\nMail");
        Files.writeString(root.resolve("Frei.md"), "Frei");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); new MailAccounts(archive);
            try (var db = db(); var sql = db.createStatement()) {
                sql.execute("INSERT INTO accounts(id,name,root,active) VALUES(1,'Konto','Konto','aktiv')");
                sql.execute("INSERT INTO remote_file VALUES(1,'aktiv','o','b','Inbox/Mail.eml','hash',1,'m',1,1)");
            }
            assertThrows(java.io.IOException.class, () -> archive.deletePaths(List.of("Frei.md", "Konto")));
            assertThrows(java.io.IOException.class, () -> archive.deletePaths(List.of("Konto/Inbox/Mail.eml")));
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("Frei.md", "Konto"), "Ziel"));
            assertTrue(Files.exists(root.resolve("Frei.md")));
            assertTrue(Files.exists(root.resolve("Konto/Inbox/Mail.eml")));
            assertTrue(archive.cachedSnapshot().orElseThrow().trashItems().isEmpty());
            try (var db = db(); var sql = db.createStatement()) { sql.execute("UPDATE remote_file SET present=0"); }
            assertEquals(1, archive.deletePaths(List.of("Konto")).trashItems().size());
        }
    }

    @Test void readOnlyArchivesCanBrowseAndSearchTrashButCannotChangeIt() throws Exception {
        Files.writeString(root.resolve("A.md"), "NurImPapierkorb");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); archive.deletePaths(List.of("A.md"));
        }
        try (var archive = new LocalArchive(root, true)) {
            var snapshot = archive.refresh();
            assertTrue(snapshot.entries().isEmpty());
            assertEquals(1, snapshot.deletedEntries().size());
            assertTrue(archive.search("NurImPapierkorb").isEmpty());
            assertEquals(1, archive.search("NurImPapierkorb", true).size());
            assertThrows(java.io.IOException.class, archive::emptyTrash);
            assertThrows(java.io.IOException.class, () -> archive.restoreTrash(snapshot.trashItems().getFirst().id(), "", "A.md"));
        }
    }

    @Test void startupCompletesTrashJournalsBeforeAndAfterTheFilesystemRename() throws Exception {
        for (boolean moved : List.of(false, true)) {
            String name = moved ? "Nachher.md" : "Vorher.md";
            Files.writeString(root.resolve(name), "JournalSuchtext");
            try (var archive = new LocalArchive(root, false)) {
                archive.refresh();
                var item = archive.deletePaths(List.of(name)).trashItems().stream()
                        .filter(i -> i.originalPath().equals(name)).findFirst().orElseThrow();
                if (!moved) Files.move(root.resolve(item.storagePath()), root.resolve(name));
                try (var db = db()) {
                    var row = TrashStore.find(db, archive.cachedSnapshot().orElseThrow().deletedEntries().stream()
                            .filter(e -> e.name().equals(name)).findFirst().orElseThrow().id());
                    ArchiveCatalog.reconcile(db, Map.of(), Map.of(row.id(), row));
                    journal(db, item, "TRASH", name, item.storagePath());
                }
            }
            try (var reopened = new LocalArchive(root, false)) {
                assertFalse(Files.exists(root.resolve(name)));
                assertTrue(reopened.cachedSnapshot().orElseThrow().entries().stream().noneMatch(e -> e.name().equals(name)));
                assertEquals(0, operations());
            }
        }
    }

    @Test void startupCompletesAnInterruptedRestoreAndPurgeIdempotently() throws Exception {
        Files.writeString(root.resolve("A.md"), "WiederherstellbarerInhalt");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); var item = archive.deletePaths(List.of("A.md")).trashItems().getFirst();
            try (var db = db()) { journal(db, item, "RESTORE", item.storagePath(), "B.md"); }
            Files.move(root.resolve(item.storagePath()), root.resolve("B.md"));
        }
        try (var archive = new LocalArchive(root, false)) {
            assertEquals("B.md", archive.cachedSnapshot().orElseThrow().entries().getFirst().path());
            assertEquals(1, archive.search("WiederherstellbarerInhalt").size());
            var item = archive.deletePaths(List.of("B.md")).trashItems().getFirst();
            try (var db = db()) { journal(db, item, "PURGE", item.storagePath(), item.storagePath()); }
            Files.delete(root.resolve(item.storagePath()));
        }
        for (int i = 0; i < 2; i++) try (var archive = new LocalArchive(root, false)) {
            assertTrue(archive.cachedSnapshot().orElseThrow().trashItems().isEmpty());
            assertTrue(archive.search("WiederherstellbarerInhalt", true).isEmpty());
            assertEquals(0, operations());
        }
    }

    @Test void purgeFailuresStayListedAndRetryWithoutDuplicatingJournalEntries() throws Exception {
        Files.writeString(root.resolve("A.md"), "NurGeloeschterInhalt");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); archive.deletePaths(List.of("A.md"));
            try (var db = db(); var sql = db.createStatement()) {
                sql.execute("CREATE TRIGGER reject_purge BEFORE DELETE ON indexed_documents BEGIN SELECT RAISE(ABORT,'test purge failure'); END");
            }
            var failed = archive.emptyTrash();
            assertEquals(1, failed.trashItems().size());
            assertFalse(failed.trashItems().getFirst().error().isBlank());
            assertEquals("PURGING", failed.trashItems().getFirst().state());
            assertEquals(1, operations());
            assertTrue(archive.search("NurGeloeschterInhalt").isEmpty());
            assertTrue(archive.search("NurGeloeschterInhalt", true).isEmpty());
            archive.emptyTrash();
            assertEquals(1, operations());
            try (var db = db(); var sql = db.createStatement()) { sql.execute("DROP TRIGGER reject_purge"); }
            assertTrue(archive.emptyTrash().trashItems().isEmpty());
            assertEquals(0, operations());
        }
    }

    @Test void repeatedDeletionAtTheSameOriginalPathDoesNotMergeDocuments() throws Exception {
        Files.writeString(root.resolve("A.md"), "ErsterInhalt");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            String first = archive.deletePaths(List.of("A.md")).deletedEntries().getFirst().id();
            Files.writeString(root.resolve("A.md"), "ZweiterInhalt");
            var active = archive.refresh().entries().getFirst();
            assertNotEquals(first, active.id());
            var snapshot = archive.deletePaths(List.of("A.md"));
            assertEquals(2, snapshot.trashItems().size());
            assertEquals(2, snapshot.deletedEntries().size());
            assertEquals(Set.of(first), archive.search("ErsterInhalt", true).keySet());
            assertEquals(Set.of(active.id()), archive.search("ZweiterInhalt", true).keySet());
        }
    }

    @Test void internalStorageCannotBeImportedMovedIntoOrTrashedDirectly() throws Exception {
        Files.writeString(root.resolve("A.md"), "A");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); var item = archive.deletePaths(List.of("A.md")).trashItems().getFirst();
            Files.writeString(root.resolve("B.md"), "B"); archive.refresh();
            assertThrows(java.io.IOException.class, () -> archive.movePaths(List.of("B.md"), ".Trash"));
            assertThrows(java.io.IOException.class, () -> archive.deletePaths(List.of(item.storagePath())));
            assertThrows(java.io.IOException.class, () -> archive.restoreTrash(item.id(), ".Trash", "A.md"));
            assertThrows(java.io.IOException.class, () -> archive.restoreTrash(item.id(), "", "A.bin"));
            assertTrue(Files.exists(root.resolve(item.storagePath())));
        }
    }

    private void journal(Connection db, LocalArchive.TrashItem item, String action, String source, String target) throws Exception {
        String state = action.equals("TRASH") ? "PREPARED" : action.equals("RESTORE") ? "RESTORING" : "PURGING";
        try (var update = db.prepareStatement("UPDATE trash_items SET state=? WHERE id=?")) {
            update.setString(1, state); update.setString(2, item.id()); update.executeUpdate();
        }
        var operation = new TrashStore.Operation(UUID.randomUUID().toString(), action,
                List.of(new TrashStore.Plan(item.id(), source, target, List.of())));
        try (var insert = db.prepareStatement("INSERT INTO trash_operations VALUES(?,?)")) {
            insert.setString(1, operation.id()); insert.setString(2, new com.google.gson.Gson().toJson(operation)); insert.executeUpdate();
        }
    }
    private int operations() throws Exception {
        try (var db = db(); var sql = db.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM trash_operations")) { return rows.getInt(1); }
    }
    private Connection db() throws Exception { return ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false); }
}
