package de.neitzel.archiver.core;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises document workflow behavior using isolated fixtures. */
class DocumentWorkflowTest {

    /** Creates the DocumentWorkflowTest fixture. */
    DocumentWorkflowTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path workspace;

    /**
     * Verifies that the document workflow keeps identity and metadata for known moves but not for copies.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void keepsIdentityAndMetadataForKnownMovesButNotForCopies() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        Files.createDirectory(root.resolve("Bücher"));
        Files.writeString(root.resolve("Roman.epub"), "gleich");
        var archive = new LocalArchive(root, false);
        var original = entry(archive, "Roman.epub");
        archive.setTags(original, List.of("Krimi", "2026"));
        archive.saveReadingPosition(original, "chapter-6/p-3");

        archive.move(original, "Bücher", "Krimi.epub");
        var moved = entry(archive, "Bücher/Krimi.epub");
        assertEquals(original.id(), moved.id());
        assertEquals(original.firstSeen(), moved.firstSeen());
        assertEquals(List.of("2026", "Krimi"), moved.tags());
        assertEquals("chapter-6/p-3", moved.position());
        assertFalse(Files.exists(root.resolve("Roman.epub")));

        Files.move(root.resolve(moved.path()), root.resolve("Bücher/Finder.epub"));
        var external = entry(archive, "Bücher/Finder.epub");
        assertEquals(original.id(), external.id());
        assertEquals(moved.tags(), external.tags());

        Files.copy(root.resolve(external.path()), root.resolve("Kopie.epub"));
        var copy = entry(archive, "Kopie.epub");
        assertNotEquals(external.id(), copy.id());
        assertTrue(copy.tags().isEmpty());
        assertNull(copy.position());
        archive.importFile(root.resolve(external.path()), "", "Import.epub", List.of("Neu"));
        var imported = entry(archive, "Import.epub");
        assertNotEquals(external.id(), imported.id());
        assertEquals(List.of("Neu"), imported.tags());
        assertNull(imported.position());
    }

    /**
     * Verifies that only associates ambiguous moves after explicit selection.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void onlyAssociatesAmbiguousMovesAfterExplicitSelection() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        Files.writeString(root.resolve("Alt.epub"), "gleich");
        var archive = new LocalArchive(root, false);
        var former = entry(archive, "Alt.epub");
        archive.setTags(former, List.of("Krimi"));
        archive.saveReadingPosition(former, "paragraph");
        Files.move(root.resolve("Alt.epub"), root.resolve("Neu.epub"));
        Files.copy(root.resolve("Neu.epub"), root.resolve("Kopie.epub"));
        var after = archive.refresh();

        assertEquals(1, after.pending().size());
        assertTrue(after.entries().stream().allMatch(file -> file.tags().isEmpty() && file.position() == null));
        var target = entry(archive, "Neu.epub");
        archive.assign(after.pending().getFirst(), target, true, true);
        var located = entry(archive, "Neu.epub");
        assertEquals(former.id(), located.id());
        assertEquals(List.of("Krimi"), located.tags());
        assertEquals("paragraph", located.position());
        assertTrue(entry(archive, "Kopie.epub").tags().isEmpty());
        assertTrue(archive.refresh().pending().isEmpty());
    }

    /**
     * Verifies that treats edited markdown and new editions as separate entries.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void treatsEditedMarkdownAndNewEditionsAsSeparateEntries() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        Files.writeString(root.resolve("Notiz.md"), "eins");
        Files.writeString(root.resolve("Buch.pdf"), "erste Ausgabe");
        var archive = new LocalArchive(root, false);
        var note = entry(archive, "Notiz.md");
        var book = entry(archive, "Buch.pdf");
        archive.setTags(note, List.of("Haus"));
        archive.setTags(book, List.of("Buch"));
        archive.saveReadingPosition(book, "page:42");
        var time = Files.getLastModifiedTime(root.resolve("Notiz.md"));
        Files.writeString(root.resolve("Notiz.md"), "zwei");
        Files.setLastModifiedTime(root.resolve("Notiz.md"), time);
        Files.move(root.resolve("Buch.pdf"), root.resolve("Andere Ausgabe.pdf"));
        Files.writeString(root.resolve("Andere Ausgabe.pdf"), "zweite Ausgabe");

        var restarted = new LocalArchive(root, false);
        var changed = entry(restarted, "Notiz.md");
        var next = entry(restarted, "Andere Ausgabe.pdf");
        assertNotEquals(note.id(), changed.id());
        assertNotEquals(book.id(), next.id());
        assertTrue(changed.tags().isEmpty());
        assertTrue(next.tags().isEmpty());
        var pending = restarted.refresh().pending();
        assertEquals(2, pending.size());
        var oldBook = pending.stream().filter(row -> row.id().equals(book.id())).findFirst().orElseThrow();
        restarted.assign(oldBook, next, true, true);
        var assigned = entry(restarted, next.path());
        assertEquals(next.id(), assigned.id());
        assertEquals(List.of("Buch"), assigned.tags());
        assertNull(assigned.position());
        assertEquals("page:42", assigned.positionToResolve());
        restarted.discard(restarted.refresh().pending().getFirst());
        assertTrue(restarted.refresh().pending().isEmpty());
    }

    /**
     * Verifies that the document workflow keeps unselected metadata available for later assignment.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void keepsUnselectedMetadataAvailableForLaterAssignment() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var file = Files.writeString(root.resolve("Buch.epub"), "erste Ausgabe");
        var archive = new LocalArchive(root, false);
        var before = entry(archive, "Buch.epub");
        archive.setTags(before, List.of("Roman"));
        archive.saveReadingPosition(before, "chapter-3");
        Files.writeString(file, "zweite Ausgabe");
        var after = entry(archive, "Buch.epub");
        archive.assign(archive.refresh().pending().getFirst(), after, true, false);
        var pending = archive.refresh().pending().getFirst();
        assertTrue(pending.tags().isEmpty());
        assertEquals("chapter-3", pending.position());
        assertEquals(List.of("Roman"), entry(archive, "Buch.epub").tags());
        archive.assign(pending, after, false, true);
        assertEquals("chapter-3", entry(archive, "Buch.epub").positionToResolve());
        assertTrue(archive.refresh().pending().isEmpty());
    }

    /**
     * Verifies that evaluates folder rules once and revalidates at placement.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void evaluatesFolderRulesOnceAndRevalidatesAtPlacement() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Archiv"));
        var invoices = Files.createDirectories(root.resolve("Haus/Rechnungen/2026/Weiter"));
        Files.writeString(root.resolve("Haus/.config"), """
                {"namingRules":[
                    {"pattern":"Rechnung-(?<jahr>[0-9]{4})-(?<id>[0-9]+)",
                     "name":"Eltern_${id}","folder":"${jahr}"},
                    {"pattern":".*","name":"Zweite_Regel"}
                ]}
                """);
        var destination = invoices.getParent();
        Files.writeString(destination.resolve(".config"), """
                {"namingRules":[{"pattern":"Rechnung-(?<jahr>[0-9]{4})-(?<id>[0-9]+)",
                    "name":"Beleg_${id}","folder":"Weiter"}]}
                """);
        var source = Files.writeString(workspace.resolve("Rechnung-2026-4711.pdf"), "neu");
        Files.writeString(destination.resolve("Beleg_4711.pdf"), "vorhanden");
        var archive = new LocalArchive(root, false);
        archive.refresh();

        var preview = archive.previewImport(source, "Haus/Rechnungen", true, null);
        assertEquals("Haus/Rechnungen/2026", preview.folder());
        assertEquals("Beleg_4711.pdf", preview.name());
        assertEquals("Beleg_4711 (2).pdf", preview.freeName());
        assertEquals("Eigen.pdf", archive.previewImport(source, "Haus", false, "Eigen.pdf").name());
        assertThrows(FileAlreadyExistsException.class,
                () -> archive.importFile(source, preview.folder(), preview.name(), List.of()));
        assertEquals("vorhanden", Files.readString(destination.resolve(preview.name())));
        assertFalse(Files.exists(destination.resolve(preview.freeName())));
        assertThrows(IOException.class,
                () -> archive.importFile(source, preview.folder(), "../2026.pdf", List.of()));
        assertThrows(IOException.class,
                () -> archive.importFile(source, preview.folder(), "Eigen.html", List.of()));

        Files.writeString(destination.resolve(".config"), "{\"base\":\"none\",\"namingRules\":null}");
        assertThrows(IOException.class,
                () -> archive.importFile(source, preview.folder(), preview.freeName(), List.of()));
        var fallback = archive.previewImport(source, "Haus/Rechnungen", true, null);
        assertEquals("Haus/Rechnungen", fallback.folder());
        assertEquals("Eltern_4711.pdf", fallback.freeName());
        assertTrue(fallback.message().contains("Unterordnervorschlag übersprungen"));
        archive.importFile(source, fallback.folder(), fallback.freeName(), List.of("2026"));
        assertEquals(List.of("2026"), entry(archive, "Haus/Rechnungen/Eltern_4711.pdf").tags());
        assertEquals("neu", Files.readString(source));

        Files.writeString(destination.resolve(".config"), "{\"namingRules\":null}");
        assertEquals(source.getFileName().toString(),
                archive.previewImport(source, "Haus/Rechnungen", true, null).name());
        var folder = archive.refresh().folders().stream().filter(item -> item.path().equals("Haus/Rechnungen/2026"))
                .findFirst().orElseThrow();
        archive.saveNamingRules(folder, "null", "");
        assertEquals("Eltern_4711.pdf", archive.previewImport(source, folder.path(), false, null).name());
        archive.saveNamingRules(folder, "", "null");
        assertEquals(source.getFileName().toString(),
                archive.previewImport(source, folder.path(), false, null).name());
    }

    /**
     * Verifies that the document workflow migrates the first stage catalog and preserves first seen.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void migratesTheFirstStageCatalogAndPreservesFirstSeen() throws Exception {
        var root = Files.createDirectory(workspace.resolve("Altarchiv"));
        Files.writeString(root.resolve("Notiz.md"), "alter Eintrag");
        var path = root.resolve(LocalArchive.DATABASE_NAME);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
                var sql = connection.createStatement()) {
            sql.execute("PRAGMA application_id = 0x41524348");
            sql.execute("PRAGMA user_version = 1");
            sql.execute("CREATE TABLE entries(path TEXT PRIMARY KEY, first_seen INTEGER, allowed INTEGER)");
            sql.execute("INSERT INTO entries VALUES('Notiz.md', 1000, 1)");
        }
        var original = Files.readAllBytes(path);
        assertEquals(Instant.ofEpochMilli(1000), entry(new LocalArchive(root, true), "Notiz.md").firstSeen());
        assertArrayEquals(original, Files.readAllBytes(path));

        var archive = new LocalArchive(root, false);
        var migrated = entry(archive, "Notiz.md");
        assertEquals(Instant.ofEpochMilli(1000), migrated.firstSeen());
        assertNotEquals(migrated.path(), migrated.id());
        archive.setTags(migrated, List.of("Alt"));
        assertEquals(List.of("Alt"), entry(new LocalArchive(root, true), "Notiz.md").tags());
    }

    /**
     * Refreshes the archive and locates the entry with the requested test path.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param path location of the file or archive entry
     * @return entry carrying its resolved identity and current metadata
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static LocalArchive.Entry entry(LocalArchive archive, String path) throws Exception {
        return archive.refresh().entries().stream().filter(file -> file.path().equals(path))
                .findFirst().orElseThrow();
    }
}
