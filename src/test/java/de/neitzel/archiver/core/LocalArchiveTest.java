package de.neitzel.archiver.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises local archive behavior using isolated fixtures. */
class LocalArchiveTest {

    /** Creates the LocalArchiveTest fixture. */
    LocalArchiveTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path workspace;

    /**
     * Verifies that the local archive shows saved folders and entries before checking current files.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void showsSavedFoldersAndEntriesBeforeCheckingCurrentFiles() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var empty = Files.createDirectory(root.resolve("Leer"));
        var folder = Files.createDirectory(root.resolve("Briefe"));
        Files.writeString(folder.resolve(".config"), """
                {"description":"Korrespondenz","hiddenFiles":"intern.*"}
                """);
        var previous = Files.writeString(folder.resolve("Brief.eml"), "Subject: Alter Betreff\r\n\r\nInhalt");
        try (var archive = new LocalArchive(root, false)) {
            assertTrue(archive.cachedSnapshot().isEmpty());
            archive.refresh();
        }
        Files.delete(previous);
        Files.delete(empty);
        Files.writeString(folder.resolve("Neu.md"), "Neu");

        try (var archive = new LocalArchive(root, false)) {
            var preview = archive.cachedSnapshot().orElseThrow();
            assertEquals("Alter Betreff", preview.entries().getFirst().subject());
            assertEquals("Briefe/Brief.eml", preview.entries().getFirst().path());
            assertEquals("intern.*", folder(preview, "Briefe").rules().hiddenFiles());
            assertNotNull(folder(preview, "Leer"));
            var progress = new java.util.ArrayList<String>();
            var updated = archive.refresh(false, progress::add);
            assertEquals(List.of("Briefe/Neu.md"), updated.entries().stream().map(LocalArchive.Entry::path).toList());
            assertTrue(updated.folders().stream().noneMatch(entry -> entry.path().equals("Leer")));
            assertTrue(progress.stream().anyMatch(message -> message.contains("2 Ordner")));
            assertTrue(progress.stream().anyMatch(message -> message.startsWith("Dateiinhalte prüfen")));
            assertTrue(progress.stream().anyMatch(message -> message.startsWith("Volltextindex")));
            assertEquals(updated.folders(), archive.cachedSnapshot().orElseThrow().folders());
        }
    }

    /**
     * Verifies that the local archive applies inherited resets and mail limits without hiding files.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void appliesInheritedResetsAndMailLimitsWithoutHidingFiles() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv %"));
        var invoices = Files.createDirectories(root.resolve("Haus/Rechnungen/2026"));
        var mail = Files.createDirectories(root.resolve("Mail/Inbox"));
        Files.createDirectory(root.resolve("Leer"));
        Files.writeString(root.resolve("Haus/.config"), """
                {"base":"none","add":["PDF"],"description":"Hausunterlagen"}
                """);
        Files.writeString(invoices.getParent().resolve(".config"), """
                {"add":["txt"]}
                """);
        Files.writeString(invoices.resolve(".config"), """
                {"remove":[".pdf"]}
                """);
        Files.writeString(mail.getParent().resolve(".config"), """
                {"type":"mail","base":"none"}
                """);
        Files.writeString(mail.resolve(".config"), """
                {"base":"all","add":["pdf"]}
                """);
        Files.writeString(invoices.resolve("a.PDF"), "pdf");
        Files.writeString(invoices.resolve("b.txt"), "text");
        Files.writeString(mail.resolve("c.eml"), "mail");
        Files.writeString(mail.resolve("d.pdf"), "pdf");
        Files.writeString(root.resolve("Haus/e.pdf"), "pdf");

        var archive = new LocalArchive(root, false);
        var snapshot = archive.refresh();
        assertEquals(List.of("Haus/Rechnungen/2026/a.PDF", "Mail/Inbox/d.pdf"),
                snapshot.entries().stream().filter(entry -> !entry.allowed())
                        .map(LocalArchive.Entry::path).sorted().toList());
        assertEquals(2, snapshot.newViolations());
        assertEquals(0, archive.refresh().newViolations());
        assertEquals("", folder(snapshot, "Haus/Rechnungen").rules().description());
        assertNotNull(folder(snapshot, "Leer"));
        assertEquals(5, snapshot.entries().size());
        assertTrue(Files.isRegularFile(root.resolve(LocalArchive.DATABASE_NAME)));
    }

    /**
     * Verifies that previews changes and preserves existing files and other config.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void previewsChangesAndPreservesExistingFilesAndOtherConfig() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var child = Files.createDirectory(root.resolve("Unterordner"));
        var config = root.resolve(".config");
        Files.writeString(config, """
                {"namingRules":[{"name":"behalten"}]}
                """);
        Files.writeString(root.resolve("a.pdf"), "a");
        Files.writeString(child.resolve("b.pdf"), "b");
        var archive = new LocalArchive(root, false);
        var initial = archive.refresh();
        var originalRules = folder(initial, "");
        var originalDate = initial.entries().getFirst().firstSeen();
        var narrower = new FolderRules(false, "", FolderRules.Base.ALL, Set.of(), Set.of("pdf"));

        assertEquals(new LocalArchive.RuleImpact(2, 2), archive.previewRules(originalRules, narrower));
        assertEquals(0, archive.refresh().newViolations());
        archive.saveRules(originalRules, narrower);

        var changed = archive.refresh();
        assertEquals(2, changed.newViolations());
        assertTrue(changed.entries().stream().noneMatch(LocalArchive.Entry::allowed));
        assertTrue(Files.exists(root.resolve("a.pdf")));
        assertTrue(Files.exists(child.resolve("b.pdf")));
        assertTrue(Files.readString(config).contains("namingRules"));
        assertEquals(originalDate, changed.entries().getFirst().firstSeen());
        Files.writeString(child.resolve("c.pdf"), "finder");
        assertEquals(1, archive.refresh().newViolations());

        archive.saveRules(folder(changed, ""), originalRules.rules());
        assertTrue(archive.refresh().entries().stream().allMatch(LocalArchive.Entry::allowed));
    }

    /**
     * Verifies that the local archive opens moved catalog read only and inspects new files without writing.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void opensMovedCatalogReadOnlyAndInspectsNewFilesWithoutWriting() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Alt"));
        Files.writeString(root.resolve("a.md"), "alt");
        var initial = new LocalArchive(root, false).refresh();
        var relocated = Files.move(root, workspace.resolve("Auf anderer SSD"));
        var database = relocated.resolve(LocalArchive.DATABASE_NAME);
        var bytes = Files.readAllBytes(database);
        Files.writeString(relocated.resolve("b.md"), "neu");
        var readOnly = new LocalArchive(relocated, true);

        var snapshot = readOnly.refresh();
        assertEquals(initial.entries().getFirst().firstSeen(), snapshot.entries().stream()
                .filter(entry -> entry.path().equals("a.md")).findFirst().orElseThrow().firstSeen());
        assertNull(snapshot.entries().stream().filter(entry -> entry.path().equals("b.md"))
                .findFirst().orElseThrow().firstSeen());
        assertThrows(java.io.IOException.class, () -> readOnly.saveRules(
                folder(snapshot, ""), new FolderRules(false, "", FolderRules.Base.NONE, Set.of(), Set.of())));
        assertArrayEquals(bytes, Files.readAllBytes(database));
        try (var paths = Files.list(relocated)) {
            assertEquals(Set.of("a.md", "b.md", LocalArchive.DATABASE_NAME),
                    paths.map(path -> path.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
        }

        var raw = Files.createDirectory(workspace.resolve("Ohne Katalog"));
        Files.writeString(raw.resolve("a.txt"), "text");
        assertEquals(1, new LocalArchive(raw, true).refresh().entries().size());
        assertFalse(Files.exists(raw.resolve(LocalArchive.DATABASE_NAME)));
    }

    /**
     * Verifies that the local archive leaves foreign database and invalid configurations intact.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void leavesForeignDatabaseAndInvalidConfigurationsIntact() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Alt"));
        var config = root.resolve(".config");
        Files.writeString(config, "{\"base\":false}");
        assertThrows(java.io.IOException.class, () -> new LocalArchive(root, false).refresh());
        var database = root.resolve(LocalArchive.DATABASE_NAME);
        assertFalse(Files.exists(database));
        assertEquals("{\"base\":false}", Files.readString(config));

        Files.writeString(config, "{}");
        Files.writeString(database, "Originaldatei");
        assertThrows(SQLException.class, () -> new LocalArchive(root, false).refresh());
        assertEquals("Originaldatei", Files.readString(database));
    }

    /**
     * Prepares the folder used to exercise local archive fixture.
     *
     * @param snapshot current catalog and folder observations
     * @param path location of the file or archive entry
     * @return folder record with the requested path in the test snapshot
     */
    private static LocalArchive.Folder folder(LocalArchive.Snapshot snapshot, String path) {
        return snapshot.folders().stream().filter(folder -> folder.path().equals(path))
                .findFirst().orElseThrow();
    }
}
