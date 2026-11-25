package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.ui.FolderContents.Row;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.grid.GridCoordinator;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;

/** A real, private two-document archive with the ordinary folder grid, FTS and display profiles. */
public final class FolderActionExamples implements PreviewProvider<FolderTab.Input, ApplicationContext> {
    public Class<FolderTab.Input> modelType() { return FolderTab.Input.class; }

    public PreviewSession<FolderTab.Input, ApplicationContext> open(String id) throws Exception {
        if (!"folder-actions".equals(id)) throw new IllegalArgumentException(id);
        var session = new Session(Files.createTempDirectory("archiver-folder-preview-"));
        try {
            session.prepare();
            return session;
        } catch (Exception | Error error) {
            try { session.close(); } catch (Exception closing) { error.addSuppressed(closing); }
            throw error;
        }
    }

    private static final class Session implements PreviewSession<FolderTab.Input, ApplicationContext>, FolderContents.RowActions {
        private final Path directory;
        private final ApplicationContext context = new ApplicationContext(FolderTab.class);
        private final Label feedback = new Label();
        private final FolderContents folder = FolderContents.managed(this::places, this::summary, this);
        private final FolderTab.Input input = folder.input();
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        private FolderTab form;
        private LocalArchive archive;
        private LocalArchive.Snapshot snapshot;

        Session(Path directory) { this.directory = directory; }

        void prepare() throws Exception {
            var root = Files.createDirectory(directory.resolve("Archiv"));
            try (var pdf = new PDDocument()) {
                var page = new PDPage();
                pdf.addPage(page);
                try (var text = new PDPageContentStream(pdf, page)) {
                    text.beginText();
                    text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    text.newLineAtOffset(50, 720);
                    text.showText("Archivbeleg RE-042: Bueromaterial");
                    text.endText();
                }
                pdf.save(root.resolve("Musterrechnung.pdf").toFile());
            }
            Files.writeString(root.resolve("Lieferbrief.md"), "Archivbeleg LS-018: Wareneingang im November.");
            archive = new LocalArchive(root, false);
            snapshot = archive.refresh();
            for (var entry : snapshot.entries())
                archive.changeTag(entry, entry.name().endsWith(".pdf") ? "bezahlt" : "Eingang", true);
            snapshot = archive.refresh();
        }

        public FolderTab.Input model() { return input; }
        public ApplicationContext context() { return context; }

        public CompletionStage<Void> ready() {
            form = folder.connect();
            var settings = new FolderViewSettings(new UserSettings(directory.resolve("config.json")));
            folder.configureViews(settings, error -> {
                feedback.setText("Anzeigeprofil: " + error.getMessage());
                ready.completeExceptionally(error);
            });
            feedback.setId("example-folder-result");
            feedback.setWrapText(true);
            var find = new Button("Ordnersuche öffnen");
            find.setOnAction(e -> folder.showFind());
            ((VBox)form.grid.getScene().getRoot()).getChildren().add(new HBox(8, find, feedback));
            folder.update(archive, snapshot, Set.of());
            folder.showFind();
            form.grid.stateProperty().addListener(changed);
            checkReady(form.grid.stateProperty().get());
            return ready;
        }

        private final ChangeListener<GridCoordinator.State<String, Row>> changed =
                (observable, before, after) -> checkReady(after);

        private void checkReady(GridCoordinator.State<String, Row> grid) {
            if (grid.phase() == GridCoordinator.Phase.ERROR) ready.completeExceptionally(grid.error());
            if (grid.phase() == GridCoordinator.Phase.READY && grid.result() != null) ready.complete(null);
        }

        private void summary() { if (form != null) feedback.setText(folder.resultSummary()); }
        private void places() {
            var row = folder.selection().get();
            if (row == null) return;
            var hit = folder.result(row.entry());
            feedback.setText("Fundstelle · " + row.path() + " · " + (hit == null ? "" : hit.snippet()));
        }
        public boolean busy() { return false; }
        public void open(FolderContents owner, Row row, boolean newTab) { report("Öffnen", List.of(row)); }
        public void external(Row row) { report("Extern öffnen", List.of(row)); }
        public void move(List<Row> rows) { report("Verschieben", rows); }
        public void delete(List<Row> rows) { report("Löschen", rows); }
        private void report(String action, List<Row> rows) {
            feedback.setText(action + " · " + String.join(", ", rows.stream().map(Row::key).toList()));
        }

        public void close() throws Exception {
            ready.cancel(false);
            try {
                if (form != null) form.grid.stateProperty().removeListener(changed);
                folder.close();
            } finally {
                try {
                    if (archive != null) archive.close();
                } finally {
                    try (var files = Files.walk(directory)) {
                        for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                    }
                }
            }
        }
    }
}
