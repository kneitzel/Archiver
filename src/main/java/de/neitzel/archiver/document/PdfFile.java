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
    /** PDF renderer associated with the open document. */
    private final PDFRenderer renderer;

    /**
     * Initializes the PDF file with the supplied path.
     *
     * @param path location of the file or archive entry
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public PdfFile(Path path) throws IOException {
        document = Loader.loadPDF(path.toFile());
        renderer = new PDFRenderer(document);
        renderer.setSubsamplingAllowed(true);
    }

    /**
     * Obtains the number of pages in the opened PDF.
     *
     * @return the number of pages in the opened PDF
     */
    public int pages() {
        return document.getNumberOfPages();
    }

    /**
     * Renders the requested PDF page for display at the chosen scale.
     *
     * @param page page being requested or displayed
     * @return rendered image of the selected page
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public synchronized BufferedImage render(int page) throws IOException {
        var size = document.getPage(page).getCropBox();
        double area = (double) size.getWidth() * size.getHeight();
        float scale = (float) Math.min(2.4, Math.min(4200.0 / Math.max(size.getWidth(), size.getHeight()),
                Math.sqrt(14_000_000 / area)));
        return renderer.renderImage(page, scale);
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
