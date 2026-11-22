package de.neitzel.archiver.archive;

import static org.junit.jupiter.api.Assertions.*;

import de.neitzel.archiver.core.LocalArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MailMigrationTest {
    @TempDir Path temporary;
    private static final String EML = "Subject: Importprobe\r\n\r\nGesicherter Inhalt\r\n";

    @Test
    void discoversCopiedDatabaseAndCompletesPreviouslyImportedFolderInPlace() throws Exception {
        var original = Files.createDirectory(temporary.resolve("EmailArchive"));
        var oldFile = original.resolve("MailArchive");
        var old = ArchiveDatabase.open(oldFile, true);
        var sourceAccount = old.register("Alt", original);
        old.index(sourceAccount, new MessageReader());
        var profile = ArchiveDatabase.Profile.imap(new ImapImport.Settings(
                "imap.example.org", 993, ImapImport.Security.TLS, "tester", List.of("INBOX"), 12));
        var source = old.configure(sourceAccount.id(), profile);
        var hash = ImapArchive.sha256(EML.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (var connection = old.connect(); var sql = connection.createStatement()) {
            sql.execute("INSERT INTO observed_file VALUES(" + sourceAccount.id()
                    + ",'Beleg.eml','" + hash + "',12345,'IMAP')");
            sql.execute("INSERT INTO remote_file VALUES(" + sourceAccount.id() + ",'" + source.id()
                    + "','object','INBOX','Beleg.eml','" + hash + "'," + EML.length() + ",'damals',1,12345)");
        }
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var copy = Files.createDirectory(root.resolve("EmailArchive"));
        Files.writeString(copy.resolve("Beleg.eml"), EML);
        Files.writeString(Files.createDirectory(root.resolve("Lose E-Mails")).resolve("Probe.eml"), EML);

        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var mail = new MailAccounts(archive);
            var local = mail.importFolder(copy, "", "Mein Konto").account();
            var copiedFile = Files.copy(oldFile, copy.resolve("MailArchive"));
            var scan = archive.refresh();
            var candidates = mail.detectLegacy(scan);
            assertEquals(1, candidates.size());
            var candidate = candidates.getFirst();
            assertEquals(copiedFile.toRealPath(), candidate.source());
            assertEquals(copy.toRealPath(), candidate.emlRoot());
            assertNull(mail.active(local));
            assertEquals(2, scan.entries().stream().filter(e -> e.extension().equals("eml")).count());
            var previousEntry = scan.entries().stream().filter(e -> e.name().equals("Beleg.eml")).findFirst().orElseThrow();
            archive.setTags(previousEntry, List.of("Probe"));

            var imported = mail.importLegacy(candidate);
            assertEquals(local, imported.account());
            assertEquals(profile, mail.active(local).profile());
            assertEquals(MailAccounts.Phase.DISABLED, mail.phase(local));
            assertEquals(List.of(local), mail.accounts());
            var updatedEntry = imported.snapshot().entries().stream().filter(e -> e.id().equals(previousEntry.id()))
                    .findFirst().orElseThrow();
            assertEquals(List.of("Probe"), updatedEntry.tags());
            assertEquals(Instant.ofEpochSecond(12345), updatedEntry.firstSeen());
            try (var connection = new ArchiveDatabase(root.resolve(LocalArchive.DATABASE_NAME)).connect();
                 var sql = connection.createStatement();
                 var binding = sql.executeQuery("SELECT owner,present FROM remote_file")) {
                assertTrue(binding.next());
                assertEquals(local.id(), binding.getLong(1));
                assertEquals(-1, binding.getInt(2));
            }
            assertTrue(mail.detectLegacy(archive.refresh()).isEmpty());
            assertEquals(-1, Files.mismatch(oldFile, copiedFile));
            assertEquals(EML, Files.readString(copy.resolve("Beleg.eml")));
        }
    }

    @Test
    void rediscoversUnfinishedGoImportAndRemovesDerivedIndexAfterRetry() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var old = Files.createDirectories(root.resolve("Alt/eml")).getParent();
        Files.writeString(old.resolve("eml/Beleg.eml"), EML);
        oldConfig(old);
        var index = old.resolve("database.search.db");
        createOldIndex(index, false);
        try (var archive = new LocalArchive(root, false)) {
            var scan = archive.refresh();
            var mail = new MailAccounts(archive);
            var candidate = mail.detectLegacy(scan).getFirst();
            assertEquals(old.resolve("eml").toRealPath(), candidate.emlRoot());
            assertTrue(mail.accounts().isEmpty());
            var rules = Files.createDirectory(root.resolve("Anderer Ordner")).resolve(".config");
            Files.writeString(rules, "kein JSON");

            assertThrows(IOException.class, () -> mail.importLegacy(candidate));
            assertTrue(Files.exists(index));
            var account = mail.accounts().getFirst();
            Files.delete(rules);

            var reopened = new MailAccounts(archive);
            assertEquals(List.of(candidate), reopened.detectLegacy(archive.refresh()));
            assertEquals(account, reopened.importLegacy(candidate).account());
            assertFalse(Files.exists(index));
            assertEquals(14, reopened.active(account).profile().days());
            assertTrue(reopened.detectLegacy(archive.refresh()).isEmpty());
        }
    }

    @Test
    void recognizesConfigurationReindexesAndRemovesOnlyTheKnownDerivedIndex() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var old = Files.createDirectory(root.resolve("Alt"));
        var eml = Files.createDirectories(old.resolve("eml/INBOX"));
        Files.writeString(eml.resolve("Beleg.eml"), EML);
        var config = oldConfig(old);
        var oldIndex = old.resolve("database.search.db");
        createOldIndex(oldIndex, false);
        var sync = old.resolve("database.db");
        Files.writeString(old.resolve("Notizen.txt"), "eigenes Original");
        createGoState(sync, eml.resolve("Beleg.eml"));
        byte[] syncBefore = Files.readAllBytes(sync);
        byte[] configBefore = Files.readAllBytes(config);

        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var accounts = new MailAccounts(archive);
            var candidate = accounts.inspectFolder(old);
            assertTrue(candidate.hasConfiguration());
            assertTrue(candidate.insideArchive());
            var imported = accounts.importFolder(old, "", candidate.name());
            assertEquals("Der alte Volltextindex wurde entfernt.", imported.cleanup());
            assertEquals(14, accounts.active(imported.account()).profile().days());
            assertEquals("imap.example.org", accounts.active(imported.account()).profile().endpoint());
            assertEquals(MailAccounts.Phase.DISABLED, accounts.phase(imported.account()));
            assertEquals(1, archive.search("Gesicherter").size());
            assertFalse(Files.exists(oldIndex));
            assertArrayEquals(configBefore, Files.readAllBytes(config));
            assertArrayEquals(syncBefore, Files.readAllBytes(sync));
            assertEquals(EML, Files.readString(eml.resolve("Beleg.eml")));
            assertTrue(archive.refresh().entries().stream().noneMatch(e -> e.name().equals("database.search.db")));
            try (var c = new ArchiveDatabase(root.resolve(LocalArchive.DATABASE_NAME)).connect();
                 var sql = c.createStatement()) {
                try (var row = sql.executeQuery("SELECT present,box FROM remote_file")) {
                    assertTrue(row.next());
                    assertEquals(-1, row.getInt(1));
                    assertEquals("7:51:INBOX", row.getString(2));
                }
                try (var row = sql.executeQuery("SELECT profile FROM sources")) {
                    assertTrue(row.next());
                    assertFalse(row.getString(1).contains("fixture-secret"));
                }
            }
        }
    }

    @Test
    void retainsUnknownIndexesAndExternalSources() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var external = Files.createDirectory(temporary.resolve("Extern"));
        Files.createDirectories(external.resolve("eml/Leer"));
        Files.writeString(external.resolve("eml/Beleg.eml"), EML);
        Files.writeString(external.resolve("config.yml"), "name: Privat\n");
        var externalIndex = external.resolve("database.search.db");
        createOldIndex(externalIndex, false);
        var internal = Files.createDirectories(root.resolve("Intern/eml"));
        Files.writeString(internal.resolve("Beleg.eml"), EML);
        var unknownIndex = internal.getParent().resolve("database.search.db");
        createOldIndex(unknownIndex, true);
        Files.writeString(internal.getParent().resolve("config.yml"), "name: Intern\n");

        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var accounts = new MailAccounts(archive);
            var adopted = accounts.importFolder(external, "Meine Emails/Privat", "Privat");
            assertTrue(Files.isDirectory(adopted.account().root().resolve("Leer")));
            assertEquals(EML, Files.readString(adopted.account().root().resolve("Beleg.eml")));
            assertTrue(Files.isRegularFile(externalIndex));
            assertTrue(Files.isRegularFile(external.resolve("eml/Beleg.eml")));
            assertNull(accounts.active(adopted.account()));

            var preserved = accounts.importFolder(internal.getParent(), "", "Intern");
            assertTrue(preserved.cleanup().contains("bleibt erhalten"));
            assertTrue(Files.isRegularFile(unknownIndex));
            assertThrows(IOException.class, () -> accounts.importFolder(external, "Meine Emails/Privat", "Zweites"));
        }
    }

    @Test
    void preservesIndexIfReindexFails() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var old = Files.createDirectories(root.resolve("Alt/eml")).getParent();
        Files.writeString(old.resolve("eml/Beleg.eml"), EML);
        Files.writeString(old.resolve("config.yml"), "name: Intern\n");
        var index = old.resolve("database.search.db");
        createOldIndex(index, false);
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var accounts = new MailAccounts(archive);
            var elsewhere = Files.createDirectory(root.resolve("Andere Daten"));
            Files.writeString(elsewhere.resolve(".config"), "kein JSON!");
            assertThrows(IOException.class, () -> accounts.importFolder(old, "", "Intern"));
            assertTrue(Files.isRegularFile(index));
            assertEquals(EML, Files.readString(old.resolve("eml/Beleg.eml")));
            Files.delete(elsewhere.resolve(".config"));
            var retry = accounts.importFolder(old, "", "Intern");
            assertEquals("Der alte Volltextindex wurde entfernt.", retry.cleanup());
            assertEquals(1, accounts.accounts().size());
        }
    }

    @Test
    void migratesProfilesBindingsAndFirstSeenFromJavaMailArchiveWithoutWritingSource() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var sourceRoot = Files.createDirectory(temporary.resolve("MailArchive-Bestand"));
        Files.writeString(sourceRoot.resolve("Beleg.eml"), EML);
        var file = temporary.resolve("MailArchive ?.sqlite");
        var legacy = ArchiveDatabase.open(file, true);
        var original = legacy.register("Alt", sourceRoot);
        legacy.index(original, new MessageReader());
        var imap = ArchiveDatabase.Profile.imap(new ImapImport.Settings(
                "imap.example.org", 993, ImapImport.Security.TLS, "name", List.of("INBOX"), 12));
        legacy.configure(original.id(), imap);
        var jmap = JmapImportTest.profile(18, List.of("A"));
        var active = legacy.configure(original.id(), jmap);
        try (var connection = legacy.connect(); var sql = connection.createStatement()) {
            var hash = ImapArchive.sha256(Files.readAllBytes(sourceRoot.resolve("Beleg.eml")));
            sql.execute("INSERT INTO observed_file VALUES(" + original.id()
                    + ",'Beleg.eml','" + hash + "',12345,'IMAP')");
            sql.execute("INSERT INTO remote_file VALUES(" + original.id() + ",'" + active.id()
                    + "','obj','box','Beleg.eml','" + hash + "',99,'damals',1,12345)");
            sql.execute("INSERT INTO jmap_state VALUES('" + active.id() + "','email-old','mailbox-old')");
        }
        byte[] originalBytes = Files.readAllBytes(file);

        try (var archive = new LocalArchive(root, false)) {
            archive.refresh();
            var service = new MailAccounts(archive);
            var source = MailAccounts.inspectDatabase(file).getFirst();
            var imported = service.importDatabase(file, source, source.root(), "Meine Emails/Alt", source.name());
            var selected = service.active(imported.account());
            assertEquals(jmap, selected.profile());
            assertNotEquals(active.id(), selected.id());
            assertEquals(Instant.ofEpochSecond(12345), archive.refresh().entries().stream()
                    .filter(e -> e.extension().equals("eml")).findFirst().orElseThrow().firstSeen());
            assertArrayEquals(originalBytes, Files.readAllBytes(file));
            try (var c = new ArchiveDatabase(root.resolve(LocalArchive.DATABASE_NAME)).connect();
                 var sql = c.createStatement()) {
                try (var row = sql.executeQuery("SELECT count(*) FROM sources")) {
                    assertTrue(row.next());
                    assertEquals(2, row.getInt(1));
                }
                try (var row = sql.executeQuery("SELECT present,source FROM remote_file")) {
                    assertTrue(row.next());
                    assertEquals(-1, row.getInt(1));
                    assertEquals(selected.id(), row.getString(2));
                }
                try (var row = sql.executeQuery("SELECT email,source FROM jmap_state")) {
                    assertTrue(row.next());
                    assertEquals("email-old", row.getString(1));
                    assertEquals(selected.id(), row.getString(2));
                }
                try (var row = sql.executeQuery("SELECT root FROM accounts")) {
                    assertTrue(row.next());
                    assertEquals("Meine Emails/Alt", row.getString(1));
                }
            }
        }
    }

    private static void createGoState(Path file, Path message) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE messages(account, mailbox, uidvalidity, uid, sha256, archive_path, state)
                    """);
            sql.execute("INSERT INTO messages VALUES('privat','INBOX',7,51,'"
                    + ImapArchive.sha256(Files.readAllBytes(message)) + "','INBOX/Beleg.eml','bound')");
        }
    }

    private static Path oldConfig(Path old) throws Exception {
        return Files.writeString(old.resolve("config.yml"), """
                schema_version: 1
                account: privat
                name: Privat
                host: imap.example.org
                username: tester
                password: fixture-secret
                folders: [INBOX]
                retention: 336h
                """);
    }

    private static void createOldIndex(Path path, boolean extra) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
             var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE mail(path,size,mtime,dir,href,body)");
            sql.execute("CREATE VIRTUAL TABLE mail_fts USING fts5(body,content='mail')");
            if (extra) {
                sql.execute("CREATE TABLE additional_backup(name)");
            }
        }
    }
}
