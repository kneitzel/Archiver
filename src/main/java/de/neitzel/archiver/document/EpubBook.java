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

public record EpubBook(String text, List<Chapter> chapters, String status, DocumentMetadata.Book metadata) {
    public EpubBook(String text, List<Chapter> chapters, String status) {
        this(text, chapters, status, null);
    }

    private static final String BLOCKS = "p,h1,h2,h3,h4,h5,h6,li,blockquote,pre,dt,dd,td,th,figcaption,div,section,article";
    private static final int MAX_TEXT = 64 * 1024 * 1024;
    private static final int MAX_CHAPTER = 10 * 1024 * 1024;
    private static final int MAX_IMAGE = 2 * 1024 * 1024;
    private static final int MAX_IMAGES = 20 * 1024 * 1024;
    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "png", "png", "jpg", "jpeg", "jpeg", "jpeg", "gif", "gif", "webp", "webp");

    public record Chapter(String label, String html, List<DocumentContent.Fragment> paragraphs) {}

    static final class ProtectedContent extends IOException {
        ProtectedContent() {
            super("Das EPUB enthält verschlüsselte Kapitel.");
        }
    }

    public List<DocumentContent.Fragment> fragments() {
        return chapters.stream().flatMap(chapter -> chapter.paragraphs().stream()).toList();
    }

    public static EpubBook read(Path path) throws IOException {
        return read(path, true);
    }

    static EpubBook index(Path path) throws IOException {
        return read(path, false);
    }

    private static EpubBook read(Path path, boolean withImages) throws IOException {
        try (var zip = new ZipFile(path.toFile())) {
            return read(zip, withImages);
        }
    }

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

    static DocumentMetadata.Book metadata(Path path) throws IOException {
        try (var zip = new ZipFile(path.toFile())) {
            return packageDocument(zip).metadata();
        }
    }

    private record PackageDocument(String path, Document document, DocumentMetadata.Book metadata) {}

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

    private static String metadataText(Element section, String name, boolean firstOnly) {
        var values = elements(section, name).stream().map(Element::text).filter(value -> !value.isBlank());
        return (firstOnly ? values.limit(1) : values).distinct().collect(java.util.stream.Collectors.joining(", "));
    }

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

    private static Document parse(byte[] data, boolean xml) throws IOException {
        return Jsoup.parse(new ByteArrayInputStream(data), null, "", xml ? Parser.xmlParser() : Parser.htmlParser());
    }

    private static List<Element> elements(Element node, String name) {
        return node.getAllElements().stream().filter(element -> {
            String tag = element.tagName();
            return tag.substring(tag.lastIndexOf(':') + 1).equals(name);
        }).toList();
    }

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

    private static final class ImageBudget {
        int remaining = MAX_IMAGES;
    }
}
