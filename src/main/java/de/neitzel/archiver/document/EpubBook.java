package de.neitzel.archiver.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

/**
 * Reads EPUB package metadata and chapters in spine order from the document container.
 *
 * @param text text to parse, index or display
 * @param chapters chapters in publication reading order
 * @param status processing outcome shown to the caller or view
 * @param metadata extracted descriptive attributes for the document
 */
public record EpubBook(String text, List<Chapter> chapters, String status, DocumentMetadata.Book metadata) {
    /**
     * Initializes the EPUB book with the supplied text.
     *
     * @param text text to parse, index or display
     * @param chapters chapters in publication reading order
     * @param status processing outcome shown to the caller or view
     */
    public EpubBook(String text, List<Chapter> chapters, String status) {
        this(text, chapters, status, null);
    }

    /** Blocks used by EPUB book. */
    private static final String BLOCKS = "p,h1,h2,h3,h4,h5,h6,li,blockquote,pre,dt,dd,td,th,figcaption,div,section,article";
    /** Upper bound on text accepted by EPUB book. */
    private static final int MAX_TEXT = 64 * 1024 * 1024;
    /** Upper bound on chapter accepted by EPUB book. */
    private static final int MAX_CHAPTER = 10 * 1024 * 1024;
    /** Upper bound on image accepted by EPUB book. */
    private static final int MAX_IMAGE = 2 * 1024 * 1024;
    /** Upper bound on images accepted by EPUB book. */
    private static final int MAX_IMAGES = 20 * 1024 * 1024;
    /** Image types used by EPUB book. */
    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "png", "png", "jpg", "jpeg", "jpeg", "jpeg", "gif", "gif", "webp", "webp");

    /**
     * Chapter label and display markup with the passage anchors used by search and navigation.
     *
     * @param label human-readable label presented in the interface
     * @param html HTML content for the document viewer
     * @param paragraphs indexed passages in chapter order
     */
    public record Chapter(String label, String html, List<DocumentContent.Fragment> paragraphs) {}

    /** Signals that the document cannot be extracted because its contents are protected. */
    static final class ProtectedContent extends IOException {
        /** Initializes the protected content for EPUB book. */
        ProtectedContent() {
            super("Das EPUB enthält verschlüsselte Kapitel.");
        }
    }

    /**
     * Flattens chapter passages in book reading order.
     *
     * @return ordered results
     */
    public List<DocumentContent.Fragment> fragments() {
        return chapters.stream().flatMap(chapter -> chapter.paragraphs().stream()).toList();
    }

    /**
     * Loads the EPUB package, metadata and chapter contents from its ZIP container.
     *
     * @param path location of the file or archive entry
     * @return publication metadata and chapters in reading order
     * @throws IOException if the EPUB archive cannot be read or exceeds extraction limits
     */
    public static EpubBook read(Path path) throws IOException {
        return read(path, true);
    }

    /**
     * Loads chapter text without embedding image payloads.
     *
     * @param path location of the file or archive entry
     * @return publication metadata and chapters in reading order
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static EpubBook index(Path path) throws IOException {
        return read(path, false);
    }

    /**
     * Loads the EPUB package, metadata and chapter contents from its ZIP container.
     *
     * @param path location of the file or archive entry
     * @param withImages whether chapter markup should include embedded image resources
     * @return publication metadata and chapters in reading order
     * @throws IOException if the EPUB archive cannot be read or exceeds extraction limits
     */
    private static EpubBook read(Path path, boolean withImages) throws IOException {
        try (var zip = new ZipFile(path.toFile())) {
            return read(zip, withImages);
        }
    }

    /**
     * Loads the EPUB package, metadata and chapter contents from its ZIP container.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @param withImages whether chapter markup should include embedded image resources
     * @return publication metadata and chapters in reading order
     * @throws IOException if the EPUB archive cannot be read or exceeds extraction limits
     */
    private static EpubBook read(ZipFile zip, boolean withImages) throws IOException {
        var publication = packageDocument(zip);
        String packagePath = publication.path();
        var opf = publication.document();
        var metadata = publication.metadata();
        var text = new StringBuilder(metadata.title());
        var files = new HashMap<String, Element>();
        for (var entry : elements(opf, "item")) {
            files.put(entry.attr("id"), entry);
        }
        var encrypted = encrypted(zip);
        var chapters = new ArrayList<Chapter>();
        int totalText = 0;
        var imageBudget = new ImageBudget();
        int protectedChapters = 0;
        int missingChapters = 0;
        for (var item : elements(opf, "itemref")) {
            var file = files.get(item.attr("idref"));
            if (file == null) {
                missingChapters++;
                continue;
            }
            String name = resource(packagePath, file.attr("href"));
            if (encrypted.contains(name)) {
                protectedChapters++;
                continue;
            }
            if (zip.getEntry(name) == null) {
                missingChapters++;
                continue;
            }
            var data = bytes(zip, name, MAX_CHAPTER);
            totalText += data.length;
            if (totalText > MAX_TEXT || chapters.size() == 5000) {
                throw new IOException("EPUB überschreitet die Größe für die Textanzeige.");
            }
            var html = parse(data, false);
            if (withImages) {
                embedImages(zip, name, html, imageBudget);
            }
            html = DocumentContent.clean(html);
            String body = html.body().text();
            text.append('\n').append(body);
            chapters.add(chapter(html, chapters.size()));
        }
        if (chapters.isEmpty()) {
            if (protectedChapters > 0) {
                throw new ProtectedContent();
            }
            throw new IOException("EPUB enthält keine lesbaren Kapitel.");
        }
        String status = protectedChapters > 0 ? "EPUB teilweise verschlüsselt (DRM)"
                : missingChapters > 0 ? "EPUB-Kapitel fehlen"
                : text.toString().isBlank() ? "EPUB ohne lesbaren Text" : "";
        return new EpubBook(text.toString(), List.copyOf(chapters), status, metadata);
    }

    /**
     * Reads package metadata without rendering chapters.
     *
     * @param path location of the file or archive entry
     * @return bibliographic metadata extracted from the publication
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static DocumentMetadata.Book metadata(Path path) throws IOException {
        try (var zip = new ZipFile(path.toFile())) {
            return packageDocument(zip).metadata();
        }
    }

    /**
     * EPUB package entry and its parsed publication metadata.
     *
     * @param path location of the file or archive entry
     * @param document document being opened, indexed or edited
     * @param metadata extracted descriptive attributes for the document
     */
    private record PackageDocument(String path, Document document, DocumentMetadata.Book metadata) {}

    /**
     * Locates and reads the EPUB package document identified by its container.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @return package entry, parsed XML and its bibliographic metadata
     * @throws IOException if the EPUB container does not identify a readable package document
     */
    private static PackageDocument packageDocument(ZipFile zip) throws IOException {
        var container = parse(bytes(zip, "META-INF/container.xml", MAX_CHAPTER), true);
        var rootfiles = elements(container, "rootfile");
        if (rootfiles.isEmpty()) {
            throw new IOException("EPUB-Paketdatei fehlt.");
        }
        String packagePath = resource("", rootfiles.getFirst().attr("full-path"));
        var opf = parse(bytes(zip, packagePath, MAX_CHAPTER), true);
        var section = elements(opf, "metadata").stream().findFirst().orElse(null);
        var metadata = section == null
                ? new DocumentMetadata.Book("", "", "", "")
                : new DocumentMetadata.Book(metadataText(section, "title", true), metadataText(section, "creator", false),
                        metadataText(section, "publisher", false), metadataText(section, "language", false));
        return new PackageDocument(packagePath, opf, metadata);
    }

    /**
     * Extracts the requested EPUB metadata value.
     *
     * @param section section of the document being read
     * @param name name used to register, select or present the item
     * @param firstOnly whether traversal can stop after the first matching element
     * @return the requested EPUB metadata value
     */
    private static String metadataText(Element section, String name, boolean firstOnly) {
        var values = elements(section, name).stream().map(Element::text).filter(value -> !value.isBlank());
        return (firstOnly ? values.limit(1) : values).distinct().collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * Builds paragraph anchors and display markup for one EPUB chapter.
     *
     * @param html HTML content for the document viewer
     * @param unit reader unit containing the saved location
     * @return chapter markup and navigable passages
     */
    private static Chapter chapter(Document html, int unit) {
        var head = html.selectFirst("h1,h2,h3,h4,h5,h6");
        String label = head == null || head.text().isBlank() ? "Kapitel " + (unit + 1) : head.text();
        var blocks = html.body().select(BLOCKS).stream()
                .filter(block -> !block.text().isBlank() && block.select(BLOCKS).size() == 1)
                .toList();
        if (blocks.isEmpty() && !html.body().text().isBlank()) {
            blocks = List.of(html.body());
        }
        var result = new ArrayList<DocumentContent.Fragment>();
        for (int index = 0; index < blocks.size(); index++) {
            var block = blocks.get(index);
            block.attr("data-archiver-paragraph", Integer.toString(index));
            result.add(new DocumentContent.Fragment(unit, index, label, block.text(),
                    DocumentContent.fingerprint(block.text())));
        }
        return new Chapter(label, html.body().outerHtml(), List.copyOf(result));
    }

    /**
     * Checks the EPUB container for protected content.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @return distinct matching values
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static Set<String> encrypted(ZipFile zip) throws IOException {
        if (zip.getEntry("META-INF/encryption.xml") == null) {
            return Set.of();
        }
        var document = parse(bytes(zip, "META-INF/encryption.xml", MAX_CHAPTER), true);
        var result = new HashSet<String>();
        for (var entry : elements(document, "EncryptedData")) {
            var methods = elements(entry, "EncryptionMethod");
            String method = methods.isEmpty() ? "" : methods.getFirst().attr("Algorithm");
            if (method.equals("http://www.idpf.org/2008/embedding")
                    || method.equals("http://ns.adobe.com/pdf/enc#RC")) {
                continue;
            }
            for (var cipher : elements(entry, "CipherReference")) {
                result.add(resource("", cipher.attr("URI")));
            }
        }
        return result;
    }

    /**
     * Parses the resource bytes as XML or HTML according to the specified mode.
     *
     * @param data serialized values or bytes to decode
     * @param xml whether to use XML rather than HTML parsing rules
     * @return parsed document available for subsequent extraction
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static Document parse(byte[] data, boolean xml) throws IOException {
        return Jsoup.parse(new ByteArrayInputStream(data), null, "", xml ? Parser.xmlParser() : Parser.htmlParser());
    }

    /**
     * Finds elements with the requested local name, including namespaced EPUB elements.
     *
     * @param node root of the JavaFX or parsed document subtree
     * @param name name used to register, select or present the item
     * @return elements with the requested local name, including namespaced EPUB elements
     */
    private static List<Element> elements(Element node, String name) {
        return node.getAllElements().stream().filter(element -> {
            String tag = element.tagName();
            return tag.substring(tag.lastIndexOf(':') + 1).equals(name);
        }).toList();
    }

    /**
     * Reads a named ZIP entry subject to the supplied byte limit.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @param name name used to register, select or present the item
     * @param max upper bound on the accepted result size
     * @return raw message or resource bytes
     * @throws IOException if the resource is missing, is a directory or exceeds the byte limit
     */
    private static byte[] bytes(ZipFile zip, String name, int max) throws IOException {
        var entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) {
            throw new IOException("EPUB-Ressource fehlt: " + name);
        }
        try (var input = zip.getInputStream(entry)) {
            var bytes = input.readNBytes(max + 1);
            if (bytes.length > max) {
                throw new IOException("EPUB-Ressource ist zu groß: " + name);
            }
            return bytes;
        }
    }

    /**
     * Resolves a chapter-relative resource reference within the EPUB container.
     *
     * @param relativeTo package path used as the base for resolving a relative EPUB resource
     * @param path location of the file or archive entry
     * @return a chapter-relative resource reference within the EPUB container
     * @throws IOException if the reference cannot be resolved to a valid internal publication path
     */
    private static String resource(String relativeTo, String path) throws IOException {
        try {
            var uri = URI.create(path.replace(" ", "%20"));
            if (uri.isAbsolute() || uri.getPath() == null || uri.getPath().isBlank()
                    || uri.getPath().startsWith("/") || uri.getPath().contains("\\")) {
                throw new IllegalArgumentException();
            }
            String base = relativeTo.substring(0, relativeTo.lastIndexOf('/') + 1);
            var result = Path.of(base + uri.getPath()).normalize();
            if (result.startsWith("..")) {
                throw new IllegalArgumentException();
            }
            return result.toString().replace(java.io.File.separatorChar, '/');
        } catch (IllegalArgumentException e) {
            throw new IOException("Ungültiger interner EPUB-Pfad: " + path, e);
        }
    }

    /**
     * Resolves chapter-local image resources for display in the EPUB reader.
     *
     * @param zip opened EPUB or fixture ZIP container
     * @param chapter chapter being rendered or indexed
     * @param html HTML content for the document viewer
     * @param budget remaining resource allowance
     */
    private static void embedImages(ZipFile zip, String chapter, Document html, ImageBudget budget) {
        for (var image : html.select("img[src]")) {
            String src = image.attr("src");
            if (src.startsWith("data:")) {
                continue;
            }
            image.removeAttr("src");
            try {
                String name = resource(chapter, src);
                String type = IMAGE_TYPES.get(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
                if (type != null && budget.remaining > 0) {
                    byte[] data = bytes(zip, name, Math.min(MAX_IMAGE, budget.remaining));
                    budget.remaining -= data.length;
                    image.attr("src", "data:image/" + type + ";base64," + Base64.getEncoder().encodeToString(data));
                }
            } catch (IOException ignored) {
                // An unavailable illustration does not prevent access to the chapter text.
            }
        }
    }

    /** Tracks remaining bytes available for embedding chapter images. */
    private static final class ImageBudget {

        /** Creates an instance of {@code ImageBudget}. */
        private ImageBudget() {}

        /** Bytes still available for embedding chapter images. */
        int remaining = MAX_IMAGES;
    }
}
