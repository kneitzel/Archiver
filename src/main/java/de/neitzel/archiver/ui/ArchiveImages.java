package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

/** Loads archive pictures and selects their position within a gallery. */
final class ArchiveImages {
    /** Extensions used by archive images. */
    private static final Set<String> EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "bmp");
    /** Preview size used by archive images. */
    private static final int PREVIEW_SIZE = 3840;

    /**
     * Ordered collection of pictures available to a reader or slideshow.
     *
     * @param name name used to register, select or present the item
     * @param pictures ordered image entries in the gallery
     * @param order filename order used when inserting an opened picture
     */
    record Gallery(String name, List<Entry> pictures, Comparator<Entry> order) {
        /**
         * Finds the selected picture's index in the current gallery.
         *
         * @param path location of the file or archive entry
         * @return i
         */
        int position(String path) {
            for (int i = 0; i < pictures.size(); i++) {
                if (pictures.get(i).path().equals(path)) return i;
            }
            return 0;
        }

        /**
         * Builds a gallery that also contains the supplied entry.
         *
         * @param selected value or rows currently selected
         * @return a gallery that also contains the supplied entry
         */
        Gallery including(Entry selected) {
            return new Gallery(name, Stream.concat(pictures.stream()
                    .filter(entry -> !entry.path().equals(selected.path())), Stream.of(selected))
                    .sorted(order).toList(), order);
        }
    }

    /**
     * Recognizes image extensions supported by the internal picture viewer.
     *
     * @param extension filename extension used for format and policy checks
     * @return true when an internal viewer supports this format
     */
    static boolean supports(String extension) {
        return EXTENSIONS.contains(extension);
    }

    /**
     * Collects the images used for navigation and slideshow playback.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param folder folder within the current archive or mailbox scope
     * @param snapshot current catalog and folder observations
     * @param hiddenExpression expression for hiding matching filenames in folder listings
     * @param numeric whether to order filename counters by value
     * @return ordered collection of archive pictures available for navigation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static Gallery gallery(LocalArchive archive, String folder, LocalArchive.Snapshot snapshot,
                           String hiddenExpression, boolean numeric) throws IOException {
        var listing = archive.readFolder(folder);
        var folders = snapshot.folders().stream()
                .map(known -> known.path().equals(folder) ? listing.folder() : known).toList();
        var hidden = HiddenFiles.entries(new LocalArchive.Snapshot(folders, listing.files(), 0, List.of()),
                hiddenExpression);
        var indexed = new HashMap<String, Entry>();
        snapshot.entries().stream().filter(entry -> entry.folder().equals(folder))
                .forEach(entry -> indexed.put(entry.path(), entry));
        var order = Comparator.comparing(Entry::name, FileNameOrder.names(numeric));
        var pictures = listing.files().stream().filter(entry -> supports(entry.extension()) && !hidden.contains(entry.id()))
                .map(entry -> indexed.getOrDefault(entry.path(), entry)).sorted(order).toList();
        return new Gallery(listing.folder().name(), pictures, order);
    }

    /**
     * Opens the image file without following its final symbolic link.
     *
     * @param path location of the file or archive entry
     * @return image to render in the reader
     * @throws IOException if the image cannot be read or decoded from the archive file
     */
    static Image load(Path path) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var image = new Image(input, PREVIEW_SIZE, PREVIEW_SIZE, true, true);
            if (image.isError()) {
                throw new IOException("Bild konnte nicht gelesen werden: " + path.getFileName(), image.getException());
            }
            return image;
        }
    }

    /**
     * Creates a resizable, aspect-preserving display surface for the image.
     *
     * @param image image to render in the reader
     * @return JavaFX container being configured
     */
    static StackPane canvas(ImageView image) {
        var pane = new StackPane(image);
        pane.setMinSize(0, 0);
        image.setPreserveRatio(true);
        image.fitWidthProperty().bind(pane.widthProperty());
        image.fitHeightProperty().bind(pane.heightProperty());
        return pane;
    }

    /** Restricts construction to the static operations on this type. */
    private ArchiveImages() {}
}
