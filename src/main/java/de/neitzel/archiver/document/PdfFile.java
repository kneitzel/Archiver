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

public final class PdfFile implements AutoCloseable {
    private final PDDocument document;
    private final PDFRenderer renderer;

    public PdfFile(Path path) throws IOException {
        document = Loader.loadPDF(path.toFile());
        renderer = new PDFRenderer(document);
        renderer.setSubsamplingAllowed(true);
    }

    public int pages() {
        return document.getNumberOfPages();
    }

    public synchronized BufferedImage render(int page) throws IOException {
        var size = document.getPage(page).getCropBox();
        double area = (double) size.getWidth() * size.getHeight();
        float scale = (float) Math.min(2.4, Math.min(4200.0 / Math.max(size.getWidth(), size.getHeight()),
                Math.sqrt(14_000_000 / area)));
        return renderer.renderImage(page, scale);
    }

    public synchronized List<DocumentContent.Fragment> text() throws IOException {
        if (!document.getCurrentAccessPermission().canExtractContent()) {
            throw new IOException("Die PDF-Berechtigungen erlauben keine Textextraktion.");
        }
        var stripper = new PageText();
        stripper.writeText(document, Writer.nullWriter());
        return List.copyOf(stripper.pages);
    }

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

    @Override public synchronized void close() throws IOException {
        document.close();
    }

    private static final class PageText extends PDFTextStripper {
        private final List<DocumentContent.Fragment> pages = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private final StringBuilder layout = new StringBuilder();

        PageText() {
            setSortByPosition(true);
            setShouldSeparateByBeads(false);
        }

        @Override protected void startPage(PDPage page) {
            text.setLength(0);
            layout.setLength(0);
            layout.append(page.getCropBox()).append(':').append(page.getRotation());
        }

        @Override protected void writeString(String value, List<TextPosition> positions) {
            text.append(value);
            for (var position : positions) {
                layout.append('|').append(Math.round(position.getXDirAdj() * 100))
                        .append(':').append(Math.round(position.getYDirAdj() * 100))
                        .append(':').append(Math.round(position.getWidthDirAdj() * 100));
            }
        }

        @Override protected void writeWordSeparator() {
            text.append(' ');
        }

        @Override protected void writeLineSeparator() {
            text.append('\n');
        }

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
