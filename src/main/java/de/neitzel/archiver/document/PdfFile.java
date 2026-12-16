package de.neitzel.archiver.document;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/** Provides page rendering, text extraction and reading anchors for an archived PDF. */
public final class PdfFile implements AutoCloseable {
    /** Document being opened, indexed or edited. */
    private final PDDocument document;
    /** Maximum edge of a single page or detail raster in physical pixels. */
    public static final int MAX_EDGE = 4200;
    /** Maximum area of one raster. */
    public static final int MAX_PIXELS = 14_000_000;

    /** Display dimensions of the crop box after applying page rotation.
     * @param width horizontal extent in PDF points
     * @param height vertical extent in PDF points
     */
    public record PageSize(double width, double height) {
        /** Computes the physical height at a requested width.
         * @param pixels target width
         * @return height in pixels
         */
        public double heightAt(double pixels) { return pixels * height / width; }

        /** Checks the full-page allocation limits before rendering.
         * @param pixels target width
         * @return whether the full page fits in a single image
         */
        public boolean fits(int pixels) {
            double rows = heightAt(pixels);
            return pixels <= MAX_EDGE && rows <= MAX_EDGE && pixels * rows <= MAX_PIXELS;
        }
    }

    /**
     * Initializes the PDF file with the supplied path.
     *
     * @param path location of the file or archive entry
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public PdfFile(Path path) throws IOException {
        document = Loader.loadPDF(path.toFile());
    }

    /**
     * Obtains the number of pages in the opened PDF.
     *
     * @return the number of pages in the opened PDF
     */
    public int pages() {
        return document.getNumberOfPages();
    }

    /** Reads the rotated page size on the rendering worker.
     * @param page zero-based page index
     * @return displayed size in PDF points
     * @throws IOException for invalid crop dimensions
     */
    public synchronized PageSize size(int page) throws IOException {
        var sheet = document.getPage(page);
        var box = sheet.getCropBox();
        double width = box.getWidth(), height = box.getHeight();
        if (!(width > 0 && height > 0) || !Double.isFinite(width + height))
            throw new IOException("Ungültige PDF-Seitengröße.");
        return sheet.getRotation() % 180 == 0 ? new PageSize(width, height) : new PageSize(height, width);
    }

    /** Creates a renderer without retaining a previous full-page bitmap between requests.
     * @return renderer for a single operation
     */
    private PDFRenderer renderer() {
        var renderer = new PDFRenderer(document);
        renderer.setSubsamplingAllowed(true);
        return renderer;
    }

    /** Renders a preview when no window dimensions are available.
     * @param page zero-based page index
     * @return bounded full-page preview
     * @throws IOException on invalid page data
     */
    public BufferedImage render(int page) throws IOException {
        return renderAtWidth(page, 1200);
    }

    /** Renders a bounded full page at the requested display resolution.
     * @param page zero-based page index
     * @param pixels target width in physical pixels
     * @return full page, reduced if necessary to stay within the raster budget
     * @throws IOException on invalid page data
     */
    public synchronized BufferedImage renderAtWidth(int page, int pixels) throws IOException {
        if (pixels <= 0) throw new IllegalArgumentException("Invalid PDF raster width");
        var size = size(page);
        double limit = Math.min(MAX_EDGE / Math.max(size.width(), size.height()),
                Math.sqrt(MAX_PIXELS / (size.width() * size.height())));
        // PDFBox floors the product of the float scale and the crop width.
        float scale = Math.min((float) limit, Math.nextUp((float) (pixels / size.width())));
        return renderer().renderImage(page, scale);
    }

    /** Renders a portion of a zoomed page directly into a bounded image.
     * The translation is in display pixels, before PDFBox applies crop origin and rotation.
     * @param page zero-based page index
     * @param pixels displayed width of the entire page in physical pixels
     * @param area visible rectangle in that coordinate system
     * @return image of only the requested region
     * @throws IOException for invalid page data or an excessive raster allocation
     */
    public synchronized BufferedImage renderRegion(int page, int pixels, java.awt.Rectangle area) throws IOException {
        if (pixels <= 0 || area.isEmpty() || area.width > MAX_EDGE || area.height > MAX_EDGE
                || (long) area.width * area.height > MAX_PIXELS) throw new IOException("Ungültiger PDF-Ausschnitt.");
        float scale = (float) (pixels / size(page).width());
        var result = new BufferedImage(area.width, area.height, BufferedImage.TYPE_INT_RGB);
        var graphics = result.createGraphics();
        try {
            graphics.setBackground(java.awt.Color.WHITE);
            graphics.clearRect(0, 0, area.width, area.height);
            graphics.translate(-area.x, -area.y);
            renderer().renderPageToGraphics(page, graphics, scale, scale,
                    org.apache.pdfbox.rendering.RenderDestination.EXPORT);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    /**
     * Extracts page text after checking the document's extraction permissions.
     *
     * @return ordered results
     * @throws IOException if extraction is disallowed by the PDF permissions or the document cannot be read
     */
    public synchronized List<DocumentContent.Fragment> text() throws IOException {
        if (!document.getCurrentAccessPermission().canExtractContent()) {
            throw new IOException("Die PDF-Berechtigungen erlauben keine Textextraktion.");
        }
        var stripper = new PageText();
        stripper.writeText(document, Writer.nullWriter());
        return List.copyOf(stripper.pages);
    }

    /**
     * Builds a stable text anchor for a page when extraction is permitted.
     *
     * @param page page being requested or displayed
     * @return page text fingerprint, or empty text when extraction is unavailable
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public synchronized String anchor(int page) throws IOException {
        if (!document.getCurrentAccessPermission().canExtractContent()) {
            return "";
        }
        var stripper = new PageText();
        stripper.setStartPage(page + 1);
        stripper.setEndPage(page + 1);
        stripper.writeText(document, Writer.nullWriter());
        return stripper.pages.isEmpty() ? "" : stripper.pages.getFirst().anchor();
    }

    /** {@inheritDoc} */
    @Override public synchronized void close() throws IOException {
        document.close();
    }

    /** Text extracted from a single PDF page with information for locating reader passages. */
    private static final class PageText extends PDFTextStripper {
        /** Available page count or page records. */
        private final List<DocumentContent.Fragment> pages = new ArrayList<>();
        /** Text to parse, index or display. */
        private final StringBuilder text = new StringBuilder();
        /** Grid presentation to capture or restore. */
        private final StringBuilder layout = new StringBuilder();

        /** Initializes the page text for PDF file. */
        PageText() {
            setSortByPosition(true);
            setShouldSeparateByBeads(false);
        }

        /** {@inheritDoc} */
        @Override protected void startPage(PDPage page) {
            text.setLength(0);
            layout.setLength(0);
            layout.append(page.getCropBox()).append(':').append(page.getRotation());
        }

        /** {@inheritDoc} */
        @Override protected void writeString(String value, List<TextPosition> positions) {
            text.append(value);
            for (var position : positions) {
                layout.append('|').append(Math.round(position.getXDirAdj() * 100))
                        .append(':').append(Math.round(position.getYDirAdj() * 100))
                        .append(':').append(Math.round(position.getWidthDirAdj() * 100));
            }
        }

        /** {@inheritDoc} */
        @Override protected void writeWordSeparator() {
            text.append(' ');
        }

        /** {@inheritDoc} */
        @Override protected void writeLineSeparator() {
            text.append('\n');
        }

        /** {@inheritDoc} */
        @Override protected void endPage(PDPage page) {
            String content = text.toString().strip();
            if (!content.isBlank()) {
                pages.add(new DocumentContent.Fragment(getCurrentPageNo() - 1, -1,
                        "Seite " + getCurrentPageNo(), content,
                        DocumentContent.fingerprint(content + "\n" + layout)));
            }
        }
    }
}
