package de.neitzel.archiver.archive;

import de.neitzel.archiver.core.LocalArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises mail file actions behavior using isolated fixtures. */
class MailFileActionsTest {

    /** Creates the MailFileActionsTest fixture. */
    MailFileActionsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Verifies that trash suspends an account and restore keeps its profile while purge removes its caches.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void trashSuspendsAnAccountAndRestoreKeepsItsProfileWhilePurgeRemovesItsCaches() throws Exception {
        Files.createDirectories(root.resolve("Konto/Inbox"));
        Files.writeString(root.resolve("Konto/Inbox/Mail.eml"), "Subject: Lokal\r\n\r\nInhalt");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var database = ArchiveDatabase.forArchive(root.resolve(LocalArchive.DATABASE_NAME));
            var account = database.register("Konto", root.resolve("Konto"));
            var profile = new ArchiveDatabase.Profile("JMAP", "https://example.test", "user", "account", 443, "TLS", List.of(), 7);
            var source = database.configure(account.id(), profile);
            var snapshot = archive.deletePaths(List.of("Konto"));
            assertTrue(database.accounts().isEmpty());
            assertEquals(profile, database.active(account.id()).profile());
            archive.restoreTrash(snapshot.trashItems().getFirst().id(), "", "Konto");
            assertEquals(account.id(), database.accounts().getFirst().id());
            assertEquals(account.root(), database.accounts().getFirst().root());
            assertEquals(profile, database.active(account.id()).profile());
            try (var db = database.connect(); var insert = db.prepareStatement("INSERT INTO jmap_account VALUES(?,?)")) {
                insert.setString(1, source.id()); insert.setString(2, "account"); insert.executeUpdate();
            }
            archive.deletePaths(List.of("Konto")); archive.emptyTrash();
            try (var db = database.connect(); var sql = db.createStatement()) {
                for (String table : List.of("accounts", "sources", "jmap_account"))
                    try (var rows = sql.executeQuery("SELECT count(*) FROM " + table)) { assertEquals(0, rows.getInt(1)); }
            }
        }
    }

    /**
     * Verifies that account moves and individual offline mail moves update both search indexes and placement ownership.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void accountMovesAndIndividualOfflineMailMovesUpdateBothSearchIndexesAndPlacementOwnership() throws Exception {
        Files.createDirectories(root.resolve("Konto/Inbox"));
        Files.createDirectory(root.resolve("Ziel"));
        Files.writeString(root.resolve("Konto/Inbox/Mail.eml"),
                "From: a@example.test\r\nTo: b@example.test\r\nSubject: SuchbarerMailbetreff\r\n\r\nNachricht");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var db = ArchiveDatabase.forArchive(root.resolve(LocalArchive.DATABASE_NAME));
            var account = db.register("Konto", root.resolve("Konto"));
            var index = db.index(account, new MessageReader());
            index.scan(true, ignored -> {});
            try (var connection = db.connect(); var sql = connection.createStatement()) {
                sql.execute("INSERT INTO placement VALUES(" + account.id() + ",'Inbox/Mail.eml','hash','imap')");
            }
            archive.refresh();
            archive.movePaths(List.of("Konto"), "Ziel");
            var relocated = db.accounts().getFirst();
            assertEquals(root.resolve("Ziel/Konto").toRealPath(), relocated.root());
            db.index(relocated, new MessageReader()).scan(true, ignored -> {});
            archive.movePaths(List.of("Ziel/Konto/Inbox/Mail.eml"), "");
            assertEquals(1, archive.search("SuchbarerMailbetreff").size());
            try (var connection = db.connect(); var sql = connection.createStatement()) {
                for (String table : List.of("mail", "placement", "observed_file")) {
                    try (var rows = sql.executeQuery("SELECT count(*) FROM " + table)) {
                        assertEquals(0, rows.getInt(1), "Old account path must leave " + table);
                    }
                }
                try (var rows = sql.executeQuery("SELECT count(*) FROM mail_fts WHERE mail_fts MATCH 'SuchbarerMailbetreff'")) {
                    assertEquals(0, rows.getInt(1));
                }
            }
            archive.deletePaths(List.of("Mail.eml", "Ziel/Konto"));
            assertTrue(archive.search("SuchbarerMailbetreff").isEmpty());
            assertTrue(db.accounts().isEmpty());
        }
    }
}
