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

final class ArchiveImages {
    private static final Set<String> EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "bmp");
    private static final int PREVIEW_SIZE = 3840;
    private static final Comparator<Entry> BY_NAME = Comparator.comparing(Entry::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Entry::name);

    record Gallery(String name, List<Entry> pictures) {
        int position(String path) {
            for (int i = 0; i < pictures.size(); i++) {
                if (pictures.get(i).path().equals(path)) return i;
            }
            return 0;
        }

        Gallery including(Entry selected) {
            return new Gallery(name, Stream.concat(pictures.stream()
                    .filter(entry -> !entry.path().equals(selected.path())), Stream.of(selected))
                    .sorted(BY_NAME).toList());
        }
    }

    static boolean supports(String extension) {
        return EXTENSIONS.contains(extension);
    }

    static Gallery gallery(LocalArchive archive, String folder, LocalArchive.Snapshot snapshot,
                           String hiddenExpression) throws IOException {
        var listing = archive.readFolder(folder);
        var folders = snapshot.folders().stream()
                .map(known -> known.path().equals(folder) ? listing.folder() : known).toList();
        var hidden = HiddenFiles.entries(new LocalArchive.Snapshot(folders, listing.files(), 0, List.of()),
                hiddenExpression);
        var indexed = new HashMap<String, Entry>();
        snapshot.entries().stream().filter(entry -> entry.folder().equals(folder))
                .forEach(entry -> indexed.put(entry.path(), entry));
        var pictures = listing.files().stream().filter(entry -> supports(entry.extension()) && !hidden.contains(entry.id()))
                .map(entry -> indexed.getOrDefault(entry.path(), entry)).sorted(BY_NAME).toList();
        return new Gallery(listing.folder().name(), pictures);
    }

    static Image load(Path path) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var image = new Image(input, PREVIEW_SIZE, PREVIEW_SIZE, true, true);
            if (image.isError()) {
                throw new IOException("Bild konnte nicht gelesen werden: " + path.getFileName(), image.getException());
            }
            return image;
        }
    }

    static StackPane canvas(ImageView image) {
        var pane = new StackPane(image);
        pane.setMinSize(0, 0);
        image.setPreserveRatio(true);
        image.fitWidthProperty().bind(pane.widthProperty());
        image.fitHeightProperty().bind(pane.heightProperty());
        return pane;
    }

    private ArchiveImages() {}
}
