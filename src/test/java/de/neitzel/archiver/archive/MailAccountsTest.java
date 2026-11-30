package de.neitzel.archiver.archive;

import de.neitzel.archiver.core.LocalArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises mail accounts behavior using isolated fixtures. */
class MailAccountsTest {

    /** Creates the MailAccountsTest fixture. */
    MailAccountsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temporary;

    /**
     * Verifies that the mail accounts creates empty accounts and reuses existing EML folders.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void createsEmptyAccountsAndReusesExistingEmlFolders() throws Exception {
        var root = Files.createDirectory(temporary.resolve("archive"));
        var inbox = Files.createDirectories(root.resolve("Mail/Existing"));
        var message = inbox.resolve("test.eml");
        Files.writeString(message, "Subject: Existing\n\nExample\n");
        Files.writeString(inbox.resolve(".config"), """
                {"description":"Mailbestand","custom":"preserved"}
                """);
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var mail = new MailAccounts(archive);
            var empty = mail.create(" Arbeitskonto ", "Mail/New");
            var existing = mail.create("Lokaler Bestand", "Mail/Existing");
            assertEquals("Arbeitskonto", empty.name());
            assertEquals(List.of(empty, existing), mail.accounts());
            assertNull(mail.active(empty));
            assertEquals(MailAccounts.Phase.DISABLED, mail.phase(empty));
            assertThrows(IOException.class, () -> mail.create("Duplikat", "Mail/New"));
            assertThrows(IOException.class, () -> mail.create("Elternordner", "Mail"));
            assertThrows(IOException.class, () -> mail.create("Unterkonto", "Mail/New/nested"));
            assertFalse(Files.exists(empty.root().resolve("nested")));
            assertTrue(archive.readFolder("Mail/Existing").folder().rules().mail());
            assertTrue(Files.readString(inbox.resolve(".config")).contains("preserved"));
            assertTrue(Files.readString(message).contains("Subject: Existing"));
        }

        var moved = Files.move(root, temporary.resolve("moved"));
        try (var archive = new LocalArchive(moved, false)) {
            var mail = new MailAccounts(archive);
            assertEquals(moved.resolve("Mail/New").toRealPath(), mail.accounts().getFirst().root());
            assertEquals(MailAccounts.Phase.DISABLED, mail.phase(mail.accounts().getFirst()));
        }
    }

    /**
     * Verifies that upgrades old archives without changing imported accounts or old files.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void upgradesOldArchivesWithoutChangingImportedAccountsOrOldFiles() throws Exception {
        var root = Files.createDirectory(temporary.resolve("archive"));
        var oldRoot = Files.createDirectories(root.resolve("Old/eml"));
        var message = oldRoot.resolve("test.eml");
        Files.writeString(message, "Subject: Old archive\n\nExample\n");
        var oldConfig = root.resolve("Old/config.yml");
        Files.writeString(oldConfig, "account: old\n");
        var oldIndex = root.resolve("Old/database.search.db");
        Files.writeString(oldIndex, "legacy index");
        var profile = new ArchiveDatabase.Profile("IMAP", "mail.example.org", "person", "", 993, "TLS", List.of(), 14);
        ArchiveDatabase.Account account;
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var mail = new MailAccounts(archive);
            account = mail.create("Altbestand", "Old/eml");
            mail.configure(account, profile);
        }
        var catalog = ArchiveDatabase.forArchive(root.resolve(LocalArchive.DATABASE_NAME));
        try (var connection = catalog.connect(); var sql = connection.createStatement()) {
            sql.execute("DROP TABLE display_profiles");
            sql.execute("CREATE TABLE legacy_mail_imports(owner INTEGER PRIMARY KEY, indexed INTEGER NOT NULL)");
            sql.execute("INSERT INTO legacy_mail_imports VALUES (" + account.id() + ", 1)");
            sql.execute("PRAGMA user_version=7");
        }

        try (var archive = new LocalArchive(root, false)) {
            assertTrue(archive.refresh().entries().stream().anyMatch(entry -> entry.subject().equals("Old archive")));
            var mail = new MailAccounts(archive);
            assertEquals(List.of(account), mail.accounts());
            assertEquals(profile, mail.active(account).profile());
            assertEquals(MailAccounts.Phase.DISABLED, mail.phase(account));
            assertEquals("account: old\n", Files.readString(oldConfig));
            assertEquals("legacy index", Files.readString(oldIndex));
        }
    }

    /**
     * Verifies that the mail accounts rejects invalid paths and restores folder rules on failure.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void rejectsInvalidPathsAndRestoresFolderRulesOnFailure() throws Exception {
        var root = Files.createDirectory(temporary.resolve("archive"));
        var noMail = Files.createDirectory(root.resolve("Documents"));
        var config = noMail.resolve(".config");
        Files.writeString(config, """
                {"base":"none","add":["pdf"],"custom":true}
                """);
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var mail = new MailAccounts(archive);
            for (String path : List.of("", "..", "../outside", "/absolute", ".Trash/new", "Documents/new")) {
                assertThrows(IOException.class, () -> mail.create("Verworfen", path), path);
            }
            assertFalse(Files.exists(noMail.resolve("new")));
            assertTrue(mail.accounts().isEmpty());
            var failure = new SQLException("Test");
            var existing = Files.createDirectory(root.resolve("Existing"));
            Files.writeString(existing.resolve(".config"), """
                    {"description":"Vorhanden","custom":true}
                    """);
            assertSame(failure, assertThrows(SQLException.class,
                    () -> archive.registerMailFolder(existing.toRealPath(), () -> { throw failure; })));
            assertFalse(archive.readFolder("Existing").folder().rules().mail());
            assertTrue(Files.readString(existing.resolve(".config")).contains("custom"));
            assertTrue(Files.readString(config).contains("custom"));
        }
    }
}
