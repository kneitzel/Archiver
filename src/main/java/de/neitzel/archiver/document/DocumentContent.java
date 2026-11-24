package de.neitzel.archiver.document;

import de.neitzel.archiver.archive.MessageReader;
import jakarta.mail.MessagingException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

public final class DocumentContent {
    private static final int MAX_MARKUP = 32 * 1024 * 1024;
    private static final Parser MARKDOWN = Parser.builder().maxOpenBlockParsers(128).build();
    private static final HtmlRenderer HTML = HtmlRenderer.builder().escapeHtml(true).build();
    private static final Cleaner CLEANER = new Cleaner(Safelist.relaxed()
            .addTags("section", "article", "figure", "figcaption", "small", "mark", "s")
            .removeAttributes("a", "href").addAttributes("img", "src", "alt")
            .addProtocols("img", "src", "data"));
    private static final java.util.regex.Pattern IMAGE = java.util.regex.Pattern.compile(
            "data:image/(?:png|jpeg|gif|webp);base64,[A-Za-z0-9+/=\\s]+", java.util.regex.Pattern.CASE_INSENSITIVE);

    public record Fragment(int unit, int block, String label, String text, String anchor) {}

    public record Fields(String subject, DocumentMetadata metadata) {
        public static final Fields EMPTY = new Fields("", DocumentMetadata.EMPTY);
    }

    public record Indexed(String text, List<Fragment> fragments, String status, Fields fields) {
        public Indexed(String text, List<Fragment> fragments, String status) {
            this(text, fragments, status, Fields.EMPTY);
        }
        static Indexed text(String text) {
            return new Indexed(text, List.of(), text.isBlank() ? "Kein lesbarer Text" : "");
        }

        public static Indexed unavailable(String status) {
            return new Indexed("", List.of(), status);
        }
    }

    public static Indexed read(Path file, String extension) {
        try {
            return switch (extension) {
                case "pdf" -> {
                    try (var pdf = new PdfFile(file)) {
                        var pages = pdf.text();
                        yield pages.isEmpty() ? Indexed.unavailable("PDF ohne Textschicht")
                                : new Indexed(join(pages), pages, "");
                    }
                }
                case "epub" -> {
                    var epub = EpubBook.index(file);
                    yield new Indexed(epub.text(), epub.fragments(), epub.status(),
                            new Fields("", new DocumentMetadata(null, epub.metadata())));
                }
                case "html", "htm", "md", "markdown" -> {
                    var html = markup(file, extension);
                    yield Indexed.text(html.title() + "\n" + html.body().text());
                }
                case "eml" -> {
                    var message = new MessageReader().searchContent(file);
                    yield new Indexed(message.text(), List.of(),
                            message.truncated() ? "Nachrichtentext teilweise indiziert" : "", mailFields(message.headers()));
                }
                default -> Indexed.unavailable("Kein Volltext für dieses Format");
            };
        } catch (InvalidPasswordException e) {
            return Indexed.unavailable("Passwortgeschütztes PDF");
        } catch (IOException | MessagingException | RuntimeException e) {
            var status = e instanceof EpubBook.ProtectedContent
                    ? "EPUB mit verschlüsseltem Inhalt (DRM)" : "Datei unlesbar oder Inhalt nicht unterstützt"
                    + (e.getMessage() == null ? "" : " · " + e.getMessage());
            return new Indexed("", List.of(), status, fields(file, extension));
        }
    }

    private static Fields mailFields(MessageReader.Headers headers) {
        return new Fields(headers.subject(), DocumentMetadata.fromMail(headers));
    }

    public static Fields fields(Path file, String extension) {
        try {
            return switch (extension) {
                case "eml" -> mailFields(new MessageReader().headers(file));
                case "epub" -> new Fields("", new DocumentMetadata(null, EpubBook.metadata(file)));
                default -> Fields.EMPTY;
            };
        } catch (IOException | MessagingException | RuntimeException unavailable) {
            return Fields.EMPTY;
        }
    }

    public static boolean supported(String extension) {
        return switch (extension) {
            case "pdf", "epub", "html", "htm", "md", "markdown", "eml" -> true;
            default -> false;
        };
    }

    public static Document markup(Path file, String extension) throws IOException {
        return clean(markupSource(file, extension));
    }

    private static Document markupSource(Path file, String extension) throws IOException {
        var bytes = markupBytes(file);
        if (extension.equals("md") || extension.equals("markdown")) {
            return Jsoup.parse(HTML.render(MARKDOWN.parse(new String(bytes, StandardCharsets.UTF_8))));
        }
        return Jsoup.parse(new java.io.ByteArrayInputStream(bytes), null, "");
    }

    private static byte[] markupBytes(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            var bytes = input.readNBytes(MAX_MARKUP + 1);
            if (bytes.length > MAX_MARKUP) throw new IOException("Dokument überschreitet die Größe für die Textanzeige.");
            return bytes;
        }
    }

    /** Original saved markup for the viewer, including styles, embedded images and the saved base URI. */
    public static String savedHtml(Path file) throws IOException {
        var bytes = markupBytes(file);
        // jsoup detects BOM and HTML charset declarations from the beginning of the byte stream.
        var head = new java.io.ByteArrayInputStream(bytes, 0, Math.min(8192, bytes.length));
        var charset = Jsoup.parse(head, null, "").charset();
        String text = new String(bytes, charset);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** A valid legacy-encoded file can expand beyond the viewer's UTF-8 string input limit. */
    public static boolean fitsHtmlTextInput(String text) {
        return text.length() <= MAX_MARKUP / 3 || text.getBytes(StandardCharsets.UTF_8).length <= MAX_MARKUP;
    }

    static Document clean(Document source) {
        source.select("script, style, template, noscript, iframe, object, embed, svg, [hidden], [aria-hidden=true]")
                .remove();
        source.select("[style]").stream()
                .filter(element -> element.attr("style").toLowerCase(Locale.ROOT)
                        .matches("(?s).*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden).*"))
                .forEach(org.jsoup.nodes.Element::remove);
        for (var image : source.select("img[src]")) {
            String value = image.attr("src").strip();
            if (!IMAGE.matcher(value).matches()) image.removeAttr("src");
        }
        var result = CLEANER.clean(source);
        result.title(source.title());
        return result;
    }

    static String join(List<Fragment> fragments) {
        return String.join("\n", fragments.stream().map(Fragment::text).toList());
    }

    public static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private DocumentContent() {}
}
