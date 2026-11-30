package de.neitzel.archiver.core;

import static org.junit.jupiter.api.Assertions.*;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.core.ReadingProgress.Saved;
import de.neitzel.archiver.document.EpubBook;
import de.neitzel.archiver.document.PdfFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises reading and search behavior using isolated fixtures. */
class ReadingAndSearchTest {

    /** Creates the ReadingAndSearchTest fixture. */
    ReadingAndSearchTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temporary;
    /** Start used by reading and search fixture. */
    private static final Anchor START = new Anchor(0, -1, 0, 0, "");

    /**
     * Verifies that the reading and search indexes five formats and shows reasons when content is unavailable.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void indexesFiveFormatsAndShowsReasonsWhenContentIsUnavailable() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        pdf(root.resolve("Belege.pdf"), "Zeilenfund Beitrag", "Zeilenfund Jahresende");
        pdf(root.resolve("Scan.pdf"), "");
        epub(root.resolve("Roman.epub"), false, "<h1>Ankunft</h1><p>Zeilenfund im Absatz.</p>");
        epub(root.resolve("Schutz.epub"), true, "<p>Verborgener Zeilenfund</p>");
        Files.writeString(root.resolve("Defekt.pdf"), "kein PDF");
        Files.writeString(root.resolve("Web.html"), """
                <html><head><title>Titelwort</title><script>unsichtbar</script></head>
                <body><p>Zeilenfund im Web</p><span hidden>versteckt</span></body></html>
                """);
        Files.writeString(root.resolve("Notiz.md"), "# Markdownwort\n\nEin **Zeilenfund**");
        Files.writeString(root.resolve("Brief.eml"), """
                From: sender@example.com
                To: recipient@example.org
                Cc: copy@example.org
                Date: Tue, 24 Nov 2026 09:14:00 +0100
                Subject: Betreffwort
                MIME-Version: 1.0
                Content-Type: multipart/mixed; boundary=x

                --x
                Content-Type: text/plain

                Zeilenfund im Brief
                --x
                Content-Type: text/plain
                Content-Disposition: attachment; filename="Anhangsname.txt"

                UnindizierterAnhangsinhalt
                --x--
                """);

        try (var archive = archive(root, false)) {
            var snapshot = archive.refresh();
            var mail = find(snapshot, "Brief.eml");
            assertEquals("Betreffwort", mail.subject());
            assertEquals("sender@example.com", mail.metadata().mail().sender());
            assertEquals("recipient@example.org", mail.metadata().mail().recipient());
            assertEquals("copy@example.org", mail.metadata().mail().cc());
            assertEquals(java.time.Instant.parse("2026-11-24T08:14:00Z").getEpochSecond(), mail.metadata().mail().sentEpochSecond());
            var book = find(snapshot, "Roman.epub").metadata().book();
            assertEquals("Buchtitel", book.title());
            assertEquals("Ada Beispiel, Bert Test", book.authors());
            assertEquals("Testverlag", book.publisher());
            assertEquals("de", book.language());
            assertEquals(book, find(snapshot, "Schutz.epub").metadata().book());
            assertEquals(book, find(archive.cachedSnapshot().orElseThrow(), "Roman.epub").metadata().book());
            assertEquals(mail.metadata(), find(archive.cachedSnapshot().orElseThrow(), "Brief.eml").metadata());
            assertEquals(Set.of("Belege.pdf", "Roman.epub", "Web.html", "Notiz.md", "Brief.eml"),
                    paths(snapshot, archive.search("Zeilenfund").keySet()));
            var pages = archive.search("Beitrag Jahresende").get(find(snapshot, "Belege.pdf").id()).places();
            assertEquals(List.of(0, 1), pages.stream().map(SearchResult.Place::unit).toList());
            var paragraph = archive.search("Zeilenfund").get(find(snapshot, "Roman.epub").id()).places().getFirst();
            assertEquals(0, paragraph.unit());
            assertEquals(1, paragraph.block());
            assertTrue(paragraph.snippet().contains("Zeilenfund"));
            assertEquals(Set.of("Brief.eml"), paths(snapshot, archive.search("Anhangsname Betreffwort").keySet()));
            assertTrue(archive.search("UnindizierterAnhangsinhalt").isEmpty());
            assertTrue(archive.search("unsichtbar").isEmpty());
            assertTrue(archive.search("versteckt").isEmpty());
            assertEquals(Set.of("Web.html"), paths(snapshot, archive.search("Titelwort").keySet()));
            assertEquals(Set.of("Notiz.md"), paths(snapshot, archive.search("Markdownwort").keySet()));
            assertEquals("PDF ohne Textschicht", find(snapshot, "Scan.pdf").searchStatus());
            assertTrue(find(snapshot, "Schutz.epub").searchStatus().contains("DRM"));
            assertTrue(find(snapshot, "Defekt.pdf").searchStatus().contains("unlesbar"));
            assertEquals(Set.of("Schutz.epub"), paths(snapshot, archive.search("Schutz").keySet()));
            assertEquals(Set.of("Scan.pdf"), paths(snapshot, archive.search("Scan").keySet()));

            Files.writeString(root.resolve("Notiz.md"), "# NeuerInhalt");
            var updated = archive.refresh();
            assertEquals(Set.of("Notiz.md"), paths(updated, archive.search("NeuerInhalt").keySet()));
            assertTrue(archive.search("Markdownwort").isEmpty());
            var indexedBook = find(updated, "Belege.pdf");
            archive.setTags(indexedBook, List.of("Beleg"));
            assertEquals(List.of("Beleg", "Termin"), archive.changeTag(indexedBook, "Termin", true));
            assertEquals(List.of("Beleg", "Termin"), archive.changeTag(indexedBook, "termin", true));
            assertEquals(List.of("Beleg"), archive.changeTag(indexedBook, "Termin", false));
            var rebuilt = archive.rebuildSearchIndex();
            assertEquals(List.of("Beleg"), find(rebuilt, "Belege.pdf").tags());
            assertEquals(indexedBook.id(), find(rebuilt, "Belege.pdf").id());
            assertEquals(Set.of("Notiz.md"), paths(rebuilt, archive.search("NeuerInhalt").keySet()));
        }
    }

    /**
     * Verifies that the reading and search restores mail subject when an existing archive has the previous index schema.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void restoresMailSubjectWhenAnExistingArchiveHasThePreviousIndexSchema() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Alt"));
        Files.writeString(root.resolve("Mail.eml"),
                "Subject: Erhaltener Betreff\r\nFrom: alt@example.org\r\n\r\nInhalt\r\n");
        String id;
        try (var archive = archive(root, false)) {
            var entry = find(archive.refresh(), "Mail.eml");
            id = entry.id();
            archive.setTags(entry, List.of("Altbestand"));
        }
        try (var connection = java.sql.DriverManager.getConnection(
                "jdbc:sqlite:" + root.resolve(LocalArchive.DATABASE_NAME));
             var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE indexed_documents DROP COLUMN metadata");
            statement.execute("ALTER TABLE indexed_documents DROP COLUMN subject");
            statement.execute("DROP TABLE catalog_folders");
            statement.execute("UPDATE document_text SET rowid=4711");
            statement.execute("PRAGMA user_version=3");
        }
        try (var archive = archive(root, false)) {
            var cached = find(archive.cachedSnapshot().orElseThrow(), "Mail.eml");
            assertEquals(id, cached.id());
            assertEquals(List.of("Altbestand"), cached.tags());
            var entry = find(archive.refresh(), "Mail.eml");
            assertEquals("Erhaltener Betreff", entry.subject());
            assertEquals("alt@example.org", entry.metadata().mail().sender());
            assertNull(entry.metadata().mail().sentEpochSecond());
            assertEquals(id, entry.id());
            assertEquals(List.of("Altbestand"), entry.tags());
            assertEquals(Set.of(id), archive.search("Erhaltener").keySet());
        }
        try (var connection = java.sql.DriverManager.getConnection(
                "jdbc:sqlite:" + root.resolve(LocalArchive.DATABASE_NAME));
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT rowid FROM document_text")) {
            assertTrue(rows.next());
            assertEquals(4711L, rows.getLong(1));
            assertFalse(rows.next());
        }
    }

    /**
     * Verifies that the reading and search formats use stable anchors and updated editions require unique matching.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void formatsUseStableAnchorsAndUpdatedEditionsRequireUniqueMatching() throws Exception {
        var path = temporary.resolve("Buch.pdf");
        pdf(path, "Seite mit stabilem Inhalt", "Noch eine Seite");
        try (var original = new PdfFile(path)) {
            var old = original.text().getFirst();
            var start = new Anchor(old.unit(), -1, 0.1, 0.43, old.anchor());
            assertTrue(original.render(0).getHeight() > 100);

            var revised = temporary.resolve("Neu.pdf");
            pdf(revised, "Neu eingefuegt", "Seite mit stabilem Inhalt", "Noch eine Seite");
            try (var edition = new PdfFile(revised)) {
                var match = ReadingProgress.relocate(start, edition.text());
                assertEquals(1, match.unit());
                assertEquals(0.43, match.y());
            }
            var duplicate = temporary.resolve("Doppelt.pdf");
            pdf(duplicate, "Seite mit stabilem Inhalt", "Seite mit stabilem Inhalt");
            try (var edition = new PdfFile(duplicate)) {
                assertNull(ReadingProgress.relocate(start, edition.text()));
            }
        }

        var first = temporary.resolve("Alt.epub");
        epub(first, false, "<h1>Titel</h1><p>Der Absatz bleibt gleich.</p>");
        var second = temporary.resolve("Neu.epub");
        epub(second, false, "<h1>Titel</h1><p>Neu.</p><p>Der Absatz bleibt gleich.</p>");
        var old = EpubBook.read(first).fragments().get(1);
        var revised = EpubBook.read(second);
        var match = ReadingProgress.relocate(new Anchor(0, 1, 0, 0, old.anchor()), revised.fragments());
        assertEquals(2, match.block());
        assertTrue(revised.chapters().getFirst().html().contains("data-archiver-paragraph=\"2\""));
    }

    /**
     * Verifies that readonly index stays in memory and newer local progress wins when writable again.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void readonlyIndexStaysInMemoryAndNewerLocalProgressWinsWhenWritableAgain() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        pdf(root.resolve("Buch.pdf"), "Abschnitt");
        var file = root.resolve(LocalArchive.DATABASE_NAME);

        try (var writable = archive(root, false)) {
            var entry = find(writable.refresh(), "Buch.pdf");
            writable.readingProgress(entry).save(saved(10, 0.2));
        }
        byte[] original = Files.readAllBytes(file);
        Files.writeString(root.resolve("Neu.md"), "ZusaetzlicherSuchtext");
        try (var readonly = archive(root, true)) {
            var snapshot = readonly.refresh();
            var entry = find(snapshot, "Buch.pdf");
            assertEquals(Set.of("Neu.md"), paths(snapshot, readonly.search("ZusaetzlicherSuchtext").keySet()));
            var progress = readonly.readingProgress(entry);
            assertEquals(0.2, progress.restore(START, List::of).anchor().y());
            progress.save(saved(20, 0.7));
            assertEquals(0.7, progress.restore(START, List::of).anchor().y());
        }
        assertArrayEquals(original, Files.readAllBytes(file));
        var copy = Files.createDirectory(temporary.resolve("Kopie"));
        Files.copy(file, copy.resolve(LocalArchive.DATABASE_NAME));
        Files.copy(root.resolve("Buch.pdf"), copy.resolve("Buch.pdf"));
        try (var separate = archive(copy, true)) {
            var progress = separate.readingProgress(find(separate.refresh(), "Buch.pdf"));
            assertEquals(0.2, progress.restore(START, List::of).anchor().y());
        }
        try (var writable = archive(root, false)) {
            var entry = find(writable.refresh(), "Buch.pdf");
            assertEquals(0.7, ReadingProgress.decode(entry.position()).anchor().y());
            writable.readingProgress(entry).save(saved(15, 0.5));
            assertEquals(0.7, writable.readingProgress(entry).restore(START, List::of).anchor().y());
        }
    }

    /**
     * Verifies that the reading and search proves former position before using it and reports when it cannot be located.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test
    void provesFormerPositionBeforeUsingItAndReportsWhenItCannotBeLocated() throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        var path = root.resolve("Buch.epub");
        epub(path, false, "<h1>Titel</h1><p>Alter Absatz</p>");
        try (var archive = archive(root, false)) {
            var original = find(archive.refresh(), "Buch.epub");
            var old = EpubBook.read(path).fragments().get(1);
            archive.readingProgress(original).save(Saved.capture(new Anchor(0, 1, 0, 0, old.anchor())));
            epub(path, false, "<h1>Titel</h1><p>Neuer Absatz</p>");
            var changed = archive.refresh();
            var entry = find(changed, "Buch.epub");
            archive.assign(changed.pending().getFirst(), entry, false, true);
            var restored = archive.readingProgress(entry).restore(START, EpubBook.read(path)::fragments);
            assertEquals(START, restored.anchor());
            assertTrue(restored.notice().contains("nicht eindeutig"));
            assertNull(find(archive.refresh(), "Buch.epub").positionToResolve());
        }
    }

    /**
     * Builds a deterministic saved reading position at the specified timestamp.
     *
     * @param time time at which the state was captured
     * @param y vertical position within the rendered content
     * @return a deterministic saved reading position at the specified timestamp
     */
    private static Saved saved(long time, double y) {
        return new Saved(Instant.ofEpochSecond(time).toString(), new Anchor(0, -1, 0, y, "anchor"));
    }

    /**
     * Prepares the archive used to exercise reading and search fixture.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param readOnly whether archive writes are disallowed
     * @return open directory archive with its requested access mode
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private LocalArchive archive(Path root, boolean readOnly) throws Exception {
        return new LocalArchive(root, readOnly, temporary.resolve("profile"));
    }

    /**
     * Prepares the paths used to exercise reading and search fixture.
     *
     * @param snapshot current catalog and folder observations
     * @param ids identifiers included in this operation
     * @return distinct matching values
     */
    private static Set<String> paths(LocalArchive.Snapshot snapshot, Set<String> ids) {
        return snapshot.entries().stream().filter(entry -> ids.contains(entry.id()))
                .map(LocalArchive.Entry::path).collect(java.util.stream.Collectors.toSet());
    }

    /**
     * Finds the document with the requested path in the fixture snapshot.
     *
     * @param snapshot current catalog and folder observations
     * @param path location of the file or archive entry
     * @return the document with the requested path in the fixture snapshot
     */
    private static LocalArchive.Entry find(LocalArchive.Snapshot snapshot, String path) {
        return snapshot.entries().stream().filter(entry -> entry.path().equals(path)).findFirst().orElseThrow();
    }

    /**
     * Prepares the PDF used to exercise reading and search fixture.
     *
     * @param path location of the file or archive entry
     * @param pages available page count or page records
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    static void pdf(Path path, String... pages) throws Exception {
        try (var document = new PDDocument()) {
            for (String text : pages) {
                var page = new PDPage();
                document.addPage(page);
                if (!text.isEmpty()) {
                    try (var stream = new PDPageContentStream(document, page)) {
                        stream.beginText();
                        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 16);
                        stream.newLineAtOffset(60, 650);
                        stream.showText(text);
                        stream.endText();
                    }
                }
            }
            document.save(path.toFile());
        }
    }

    /**
     * Prepares the EPUB used to exercise reading and search fixture.
     *
     * @param path location of the file or archive entry
     * @param drm information about protected publication resources
     * @param body content used to build the message, request or document
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    static void epub(Path path, boolean drm, String body) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            put(zip, "META-INF/container.xml", """
                    <container><rootfiles><rootfile full-path="OPS/content.opf"/></rootfiles></container>
                    """);
            put(zip, "OPS/content.opf", """
                    <package xmlns:dc="http://purl.org/dc/elements/1.1/">
                      <metadata>
                        <dc:title>Buchtitel</dc:title>
                        <dc:creator>Ada Beispiel</dc:creator>
                        <dc:creator>Bert Test</dc:creator>
                        <dc:publisher>Testverlag</dc:publisher>
                        <dc:language>de</dc:language>
                      </metadata>
                      <manifest><item id="kapitel" href="kapitel.xhtml" media-type="application/xhtml+xml"/></manifest>
                      <spine><itemref idref="kapitel"/></spine>
                    </package>
                    """);
            put(zip, "OPS/kapitel.xhtml", "<html><body>" + body + "</body></html>");
            if (drm) {
                put(zip, "META-INF/encryption.xml", """
                        <encryption xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
                          <enc:EncryptedData><enc:EncryptionMethod Algorithm="opaque"/>
                          <enc:CipherData><enc:CipherReference URI="OPS/kapitel.xhtml"/></enc:CipherData></enc:EncryptedData>
                        </encryption>
                        """);
            }
        }
    }

    /**
     * Writes a named resource into the synthetic EPUB container.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @param name name used to register, select or present the item
     * @param text text to parse, index or display
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void put(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
