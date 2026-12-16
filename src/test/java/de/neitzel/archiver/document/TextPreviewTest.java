package de.neitzel.archiver.document;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises offline text conversion with synthetic documents. */
class TextPreviewTest {
    /** Temporary source folder. */
    @TempDir Path root;

    /** Constructs a new fixture. */
    TextPreviewTest() {}

    /** Checks BOM decoding and inert text nodes.
     * @throws Exception on fixture failure
     */
    @Test void literalText() throws Exception {
        var path = root.resolve("Brief.TXT");
        String text = "\t Ä\r\n\r\n<img src='https://invalid.invalid'>\rEnde";
        for (var encoding : java.util.List.of(StandardCharsets.UTF_8, StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE)) {
            Files.writeString(path, "\ufeff" + text, encoding);
            var view = new PlainText(path).decode(null).preview();
            assertEquals("\t Ä\n\n<img src='https://invalid.invalid'>\nEnde", view.text());
            assertTrue(Jsoup.parse(view.body()).select("img").isEmpty());
            assertEquals(view.text(), Jsoup.parse(view.body()).body().wholeText());
        }
        Files.writeString(path, text);
        assertTrue(new PlainText(path).decode(null).preview().text().contains("Ä"));
        assertTrue(DocumentContent.read(path, "txt").text().isEmpty());
    }

    /** Checks unmarked Unicode, Windows punctuation, forced legacy decoding and snapshot identity.
     * @throws Exception on fixture failure
     */
    @Test void automaticAndExplicitEncodings() throws Exception {
        var path = root.resolve("Note.txt");
        String text = "Grüße aus Köln – 12 €";
        for (String name : java.util.List.of("UTF-8", "UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE", "windows-1252")) {
            var encoding = Charset.forName(name);
            Files.writeString(path, text, encoding);
            var view = new PlainText(path).decode(null);
            assertEquals(encoding, view.charset());
            assertEquals(text, view.preview().text());
            assertFalse(view.replacements());
        }
        for (String name : java.util.List.of("ISO-8859-15", "IBM850", "x-MacRoman", "UTF-16BE", "UTF-16LE")) {
            var encoding = Charset.forName(name);
            assertTrue(PlainText.ENCODINGS.contains(encoding));
            String sample = name.startsWith("UTF-16") ? "文書" : "Grüße <script>";
            Files.writeString(path, sample, encoding);
            var source = new PlainText(path);
            Files.writeString(path, "another file");
            var view = source.decode(encoding);
            assertEquals(sample, view.preview().text());
            assertTrue(Jsoup.parse(view.preview().body()).select("script").isEmpty());
        }
        Files.write(path, new byte[]{(byte) 0xf6});
        var source = new PlainText(path);
        assertEquals("ö", source.decode(null).preview().text());
        assertTrue(source.decode(StandardCharsets.UTF_8).replacements());
        assertEquals("ö", source.decode(StandardCharsets.ISO_8859_1).preview().text());
        assertArrayEquals(new byte[]{(byte) 0xf6}, Files.readAllBytes(path));
    }

    /** Marks binary, malformed and empty input while keeping manual decoding available.
     * @throws Exception on fixture failure
     */
    @Test void damagedAndEmptyText() throws Exception {
        var path = root.resolve("input.txt");
        Files.writeString(path, "");
        assertTrue(new PlainText(path).decode(null).preview().text().isEmpty());
        Files.write(path, new byte[]{0, 0});
        assertTrue(new PlainText(path).decode(null).replacements());
        Files.write(path, new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'A', (byte) 0xe4});
        var source = new PlainText(path);
        assertEquals("A\ufffd", source.decode(null).preview().text());
        assertTrue(source.decode(null).replacements());
        assertTrue(source.decode(StandardCharsets.ISO_8859_1).preview().text().endsWith("Aä"));
    }

    /** Avoids a false fallback when truncation splits a UTF-8 character.
     * @throws Exception on fixture failure
     */
    @Test void largeTextShowsBoundedPrefix() throws Exception {
        var prefix = "A".repeat(TextPreview.LIMIT - 1);
        var source = new PlainText(Files.writeString(root.resolve("large.txt"), prefix + "€"));
        assertTrue(source.truncated());
        var view = source.decode(null);
        assertEquals(StandardCharsets.UTF_8, view.charset());
        assertEquals(prefix, view.preview().text());
        assertFalse(view.replacements());
    }

    /** Checks invalid RTF and input bounds.
     * @throws Exception on fixture failure
     */
    @Test void rejectsUnreadableRichText() throws Exception {
        var path = root.resolve("invalid");
        for (var bytes : java.util.List.of(new byte[0], new byte[]{(byte) 0xf6}, new byte[]{0, 0}, new byte[TextPreview.LIMIT + 1])) {
            Files.write(path, bytes);
            assertThrows(IOException.class, () -> TextPreview.readRtf(path));
        }
        Files.writeString(path, "{\\rtf1{\\pict\\pngblip 0000}}");
        assertThrows(IOException.class, () -> TextPreview.readRtf(path));
    }

    /** Verifies ANSI bytes, escapes, Unicode, blank paragraphs and style transitions.
     * @throws Exception on fixture failure
     */
    @Test void limitedRichText() throws Exception {
        var input = "{\\rtf1\\ansi\\ansicpg1252 Gr\u00fc\\'dfen \\u937?\\par\\par "
                + "\\b Fett\\b0 \\i Kursiv\\i0 \\ul Linie\\ulnone <script>test</script>"
                + "{\\field{\\*\\fldinst HYPERLINK \"https://invalid.invalid\"}{\\fldrslt Link}}\\par}";
        var path = Files.writeString(root.resolve("Brief.RTF"), input, StandardCharsets.ISO_8859_1);
        var view = TextPreview.readRtf(path);
        assertTrue(view.text().contains("Grüßen Ω"), view.text());
        var doc = Jsoup.parse(view.body());
        assertTrue(doc.select("script,a,img,object,iframe,style,[src],[href]").isEmpty());
        assertTrue(doc.select("p").size() >= 3);
        assertEquals("Fett", doc.select("strong").text());
        assertEquals("Kursiv", doc.select("em").text());
        assertTrue(doc.select("u").text().contains("Linie"));
        assertEquals(input, Files.readString(path, StandardCharsets.ISO_8859_1));
    }
}
