package de.neitzel.archiver.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.StyleConstants;
import javax.swing.text.rtf.RTFEditorKit;
import org.jsoup.nodes.Document;

/** Offline text presentation generated exclusively from text nodes.
 * @param body offline HTML for display
 * @param text unformatted searchable text
 */
public record TextPreview(String body, String text) {
    /** Input and decoded character ceiling. */
    static final int LIMIT = 2 * 1024 * 1024;
    /** Maximum number of distinct styled runs. */
    private static final int RUNS = 20_000;

    /** Reads one RTF document without following resources.
     * @param file source document
     * @return inert preview and plain text
     * @throws IOException for invalid, empty or oversized content
     */
    public static TextPreview readRtf(Path file) throws IOException {
        byte[] bytes;
        try (var stream = Files.newInputStream(file)) {
            bytes = stream.readNBytes(LIMIT + 1);
        }
        if (bytes.length > LIMIT) throw new IOException("Datei zu groß für die Vorschau (max. 2 MiB).");
        if (bytes.length == 0) throw new IOException("Die Datei ist leer.");
        var doc = Document.createShell("");
        String text = styled(bytes, doc);
        var result = DocumentContent.clean(doc);
        result.outputSettings().prettyPrint(false);
        result.body().addClass("text-document");
        String html = result.body().outerHtml();
        if (html.length() > 6 * LIMIT) throw new IOException("Vorschau zu groß.");
        return new TextPreview(html, text);
    }

    /** Escapes literal TXT without interpreting markup or URLs.
     * @param text normalized characters
     * @return markup for the script-disabled reader
     */
    static TextPreview literal(String text) {
        var doc = Document.createShell("");
        doc.outputSettings().prettyPrint(false);
        doc.body().addClass("text-document").appendElement("div").appendText(text);
        return new TextPreview(doc.body().outerHtml(), text);
    }

    /** Maps paragraphs and supported character attributes to inert elements.
     * @param bytes original RTF stream
     * @param doc output document
     * @return extracted characters
     * @throws IOException for unsupported or excessively complex documents
     */
    private static String styled(byte[] bytes, Document doc) throws IOException {
        var raw = new String(bytes, StandardCharsets.ISO_8859_1).strip();
        if (!raw.startsWith("{\\rtf1") || !raw.endsWith("}") || raw.contains("\\bin")
                || raw.chars().filter(c -> c == '\\' || c == '{').count() > 100_000)
            throw new IOException("Ungültiges oder nicht unterstütztes RTF-Dokument.");
        var model = new DefaultStyledDocument();
        try {
            new RTFEditorKit().read(new ByteArrayInputStream(bytes), model, 0);
            if (model.getLength() > LIMIT) throw new IOException("RTF-Text zu lang.");
            String text = model.getText(0, model.getLength());
            if (text.isBlank()) throw new IOException("Kein lesbarer RTF-Text.");
            int runs = 0;
            for (int start = 0; start < text.length();) {
                var paragraph = doc.body().appendElement("p");
                int end = Math.min(text.length(), model.getParagraphElement(start).getEndOffset());
                while (start < end) {
                    if (++runs > RUNS) throw new IOException("Zu viele RTF-Formatwechsel.");
                    var run = model.getCharacterElement(start);
                    int next = Math.min(end, run.getEndOffset());
                    var attributes = run.getAttributes();
                    var span = paragraph;
                    if (StyleConstants.isBold(attributes)) span = span.appendElement("strong");
                    if (StyleConstants.isItalic(attributes)) span = span.appendElement("em");
                    if (StyleConstants.isUnderline(attributes)) span = span.appendElement("u");
                    span.appendText(text.substring(start, next).replace("\n", ""));
                    start = next;
                }
            }
            return text;
        } catch (BadLocationException | RuntimeException invalid) {
            throw new IOException("RTF-Dokument konnte nicht gelesen werden.", invalid);
        }
    }
}
