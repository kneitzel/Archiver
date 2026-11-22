package de.neitzel.archiver.document;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DocumentContentHtmlTest {
    @TempDir Path temporary;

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
