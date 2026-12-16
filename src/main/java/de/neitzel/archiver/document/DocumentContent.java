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

/** Produces reader content and bounded indexable passages for supported archived document formats. */
public final class DocumentContent {
    /** Upper bound on markup accepted by document content. */
    private static final int MAX_MARKUP = 32 * 1024 * 1024;
    /** Markdown used by document content. */
    private static final Parser MARKDOWN = Parser.builder().maxOpenBlockParsers(128).build();
    /** HTML used by document content. */
    private static final HtmlRenderer HTML = HtmlRenderer.builder().escapeHtml(true).build();
    /** Cleaner used by document content. */
    private static final Cleaner CLEANER = new Cleaner(Safelist.relaxed()
            .addTags("section", "article", "figure", "figcaption", "small", "mark", "s")
            .removeAttributes("a", "href").addAttributes("img", "src", "alt")
            .addProtocols("img", "src", "data"));
    /** Compiled pattern for matching image in document content. */
    private static final java.util.regex.Pattern IMAGE = java.util.regex.Pattern.compile(
            "data:image/(?:png|jpeg|gif|webp);base64,[A-Za-z0-9+/=\\s]+", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Indexed reader passage with its unit, block and stable text anchor.
     *
     * @param unit reader unit containing the saved location
     * @param block position within the indexed unit of the document
     * @param label human-readable label presented in the interface
     * @param text text to parse, index or display
     * @param anchor text fingerprint used to recognize the passage or page
     */
    public record Fragment(int unit, int block, String label, String text, String anchor) {}

    /**
     * Mail subject and document metadata extracted for the archive index.
     *
     * @param subject subject extracted from the message headers
     * @param metadata extracted descriptive attributes for the document
     */
    public record Fields(String subject, DocumentMetadata metadata) {
        /** Empty option in the fields selection. */
        public static final Fields EMPTY = new Fields("", DocumentMetadata.EMPTY);
    }

    /**
     * Searchable text and passage locations with metadata and extraction status.
     *
     * @param text text to parse, index or display
     * @param fragments indexed passages in document order
     * @param status processing outcome shown to the caller or view
     * @param fields extracted or displayed metadata values
     */
    public record Indexed(String text, List<Fragment> fragments, String status, Fields fields) {
        /**
         * Initializes the indexed for document content with the supplied text.
         *
         * @param text text to parse, index or display
         * @param fragments indexed passages in document order
         * @param status processing outcome shown to the caller or view
         */
        public Indexed(String text, List<Fragment> fragments, String status) {
            this(text, fragments, status, Fields.EMPTY);
        }
        /**
         * Resolves displayable text from the document's extracted content.
         *
         * @param text text to parse, index or display
         * @return displayable text from the document's extracted content
         */
        static Indexed text(String text) {
            return new Indexed(text, List.of(), text.isBlank() ? "Kein lesbarer Text" : "");
        }

        /**
         * Records why the reader could not provide searchable text.
         *
         * @param status processing outcome shown to the caller or view
         * @return indexing outcome that retains the reason content could not be read
         */
        public static Indexed unavailable(String status) {
            return new Indexed("", List.of(), status);
        }
    }

    /**
     * Dispatches to the extractor for the document extension and captures its indexing outcome.
     *
     * @param file file accessed by the operation
     * @param extension filename extension used for format and policy checks
     * @return extracted text, indexed passages and format-specific status
     */
    public static Indexed read(Path file, String extension) {
        try {
            return switch (extension) {
                case "rtf" -> new Indexed(TextPreview.readRtf(file).text(), List.of(),
                        "Vereinfachter RTF-Text · Tabellen und Felder ggf. unvollständig");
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

    /**
     * Collects mail-specific metadata for the document index.
     *
     * @param headers message headers extracted from the EML file
     * @return mail-specific metadata for the document index
     */
    private static Fields mailFields(MessageReader.Headers headers) {
        return new Fields(headers.subject(), DocumentMetadata.fromMail(headers));
    }

    /**
     * Collects format-specific metadata independently of the extracted text.
     *
     * @param file file accessed by the operation
     * @param extension filename extension used for format and policy checks
     * @return format-specific metadata independently of the extracted text
     */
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

    /**
     * Checks whether an internal reader supports this file format.
     *
     * @param extension filename extension used for format and policy checks
     * @return true when an internal reader supports this file format
     */
    public static boolean supported(String extension) {
        return switch (extension) {
            case "pdf", "epub", "html", "htm", "md", "markdown", "eml", "rtf", "txt" -> true;
            default -> false;
        };
    }

    /**
     * Reads markup and removes nodes unsuitable for full-text indexing.
     *
     * @param file file accessed by the operation
     * @param extension filename extension used for format and policy checks
     * @return parsed document available for subsequent extraction
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public static Document markup(Path file, String extension) throws IOException {
        return clean(markupSource(file, extension));
    }

    /**
     * Loads saved HTML with its detected character encoding.
     *
     * @param file file accessed by the operation
     * @param extension filename extension used for format and policy checks
     * @return saved HTML with its detected character encoding
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static Document markupSource(Path file, String extension) throws IOException {
        var bytes = markupBytes(file);
        if (extension.equals("md") || extension.equals("markdown")) {
            return Jsoup.parse(HTML.render(MARKDOWN.parse(new String(bytes, StandardCharsets.UTF_8))));
        }
        return Jsoup.parse(new java.io.ByteArrayInputStream(bytes), null, "");
    }

    /**
     * Decodes the original bytes of a saved markup document.
     *
     * @param file file accessed by the operation
     * @return raw message or resource bytes
     * @throws IOException if the file cannot be read or exceeds the markup size limit
     */
    private static byte[] markupBytes(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            var bytes = input.readNBytes(MAX_MARKUP + 1);
            if (bytes.length > MAX_MARKUP) throw new IOException("Dokument überschreitet die Größe für die Textanzeige.");
            return bytes;
        }
    }

    /**
     * Original saved markup for the viewer, including styles, embedded images and the saved base URI.
     *
     * @param file file accessed by the operation
     * @return the locally saved HTML source for the document viewer
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public static String savedHtml(Path file) throws IOException {
        var bytes = markupBytes(file);
        // jsoup detects BOM and HTML charset declarations from the beginning of the byte stream.
        var head = new java.io.ByteArrayInputStream(bytes, 0, Math.min(8192, bytes.length));
        var charset = Jsoup.parse(head, null, "").charset();
        String text = new String(bytes, charset);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /**
     * A valid legacy-encoded file can expand beyond the viewer's UTF-8 string input limit.
     *
     * @param text text to parse, index or display
     * @return true when the saved html fits the indexing input limit
     */
    public static boolean fitsHtmlTextInput(String text) {
        return text.length() <= MAX_MARKUP / 3 || text.getBytes(StandardCharsets.UTF_8).length <= MAX_MARKUP;
    }

    /**
     * Removes active or non-text markup before extracting searchable content.
     *
     * @param source parsed markup to sanitize for extraction
     * @return parsed document available for subsequent extraction
     */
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

    /**
     * Combines extracted passages in reader order, separated by line breaks.
     *
     * @param fragments indexed passages in document order
     * @return passage texts joined in document order
     */
    static String join(List<Fragment> fragments) {
        return String.join("\n", fragments.stream().map(Fragment::text).toList());
    }

    /**
     * Computes the byte count and content digest used to verify the archived copy.
     *
     * @param value value to apply or decode
     * @return encoded content digest
     */
    public static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Restricts construction to the static operations on this type. */
    private DocumentContent() {}
}
