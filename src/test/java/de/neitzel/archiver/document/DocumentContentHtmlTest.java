package de.neitzel.archiver.document;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises document content HTML behavior using isolated fixtures. */
class DocumentContentHtmlTest {

    /** Creates the DocumentContentHtmlTest fixture. */
    DocumentContentHtmlTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temporary;

    /**
     * Verifies that viewer source preserves saved markup and detects legacy charset and bom.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void viewerSourcePreservesSavedMarkupAndDetectsLegacyCharsetAndBom() throws Exception {
        String html = "<meta charset='windows-1252'><base href='https://example.test/'><style>p{color:red}</style><p>Beleg · 48 €</p>";
        var file = temporary.resolve("beleg.htm");
        Files.writeString(file, html, java.nio.charset.Charset.forName("windows-1252"));
        assertEquals(html, DocumentContent.savedHtml(file));
        Files.writeString(file, html, java.nio.charset.StandardCharsets.UTF_16);
        assertEquals(html, DocumentContent.savedHtml(file));
    }

    /**
     * Verifies that search indexing keeps its text only preparation.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void searchIndexingKeepsItsTextOnlyPreparation() throws Exception {
        String source = "<title>Saved title</title><style>.x{background:url(https://example.test/image)}</style>"
                + "<script>hiddenScriptText()</script><p>Readable article</p>"
                + "<img src='data:image/svg+xml;base64,PHN2Zz4='><img src='data:image/png;base64,YWJj'>";
        var file = Files.writeString(temporary.resolve("page.html"), source);
        assertEquals(java.util.List.of("data:image/png;base64,YWJj"),
                DocumentContent.markup(file, "html").select("img[src]").eachAttr("src"));
        var indexed = DocumentContent.read(file, "html");
        assertTrue(indexed.text().contains("Saved title"));
        assertTrue(indexed.text().contains("Readable article"));
        assertFalse(indexed.text().contains("hiddenScriptText"));
        assertFalse(indexed.text().contains("background"));
        assertEquals(source, Files.readString(file));
    }
}
