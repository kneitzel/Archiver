package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletionStage;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.util.Subscription;

/** Loads local folder rows into the same grid and controller used by the archive browser. */
public final class FolderExamples implements PreviewProvider<FolderTab.Input, ApplicationContext> {
    public Class<FolderTab.Input> modelType() { return FolderTab.Input.class; }

    public PreviewSession<FolderTab.Input, ApplicationContext> open(String id) {
        if (!List.of("archive-folder", "folder-groups").contains(id)) throw new IllegalArgumentException("Unknown example " + id);
        return new Session(id);
    }

    private static final class Session implements FolderTab.Owner, PreviewSession<FolderTab.Input, ApplicationContext> {
        private final ObservableList<FolderContents.Row> rows;

        Session(String id) {
            rows = id.equals("folder-groups") ? FXCollections.observableArrayList(
                    row("1", "README", "/", "Ohne Endung", "", ""),
                    row("2", "Brief.txt", "Post/Eingang", "Text", "", ""),
                    row("3", "Antwort.txt", "Post/Eingang West", "Text", "", ""),
                    row("4", "Index", "Post", "Ohne Endung", "", "")) : FXCollections.observableArrayList(
                row("042", "Musterrechnung.pdf", "Rechnungen", "PDF", "bezahlt", "Rechnung RE-2026-042"),
                row("043", "Lieferbrief.txt", "Post", "Text", "Eingang", "Lieferung im November"));
        }

        private final FolderTab.Input input = new FolderTab.Input(this, new SimpleBooleanProperty(false));
        private final ApplicationContext services = new ApplicationContext(FolderTab.class);
        private final ReadOnlyObjectWrapper<FolderContents.Row> selection = new ReadOnlyObjectWrapper<>();
        private FolderTab form;
        private FolderTab.State state;
        private Subscription grouping = Subscription.EMPTY;

        private static FolderContents.Row row(String id, String name, String folder, String type,
                                               String tag, String snippet) {
            var archiveFolder = folder.equals("/") ? "" : folder;
            int dot = name.lastIndexOf('.');
            var entry = new Entry(archiveFolder.isEmpty() ? name : archiveFolder + "/" + name, archiveFolder, name,
                    dot < 0 ? "" : name.substring(dot + 1),
                    Instant.parse("2026-11-24T09:00:00Z"), true, id, List.of(tag), "", "", "", "Indiziert", "");
            return new FolderContents.Row(entry, null, name, folder, type, tag,
                    entry.searchStatus(), "24.11.2026", "Erlaubt", snippet);
        }

        public ObservableList<FolderContents.Row> rows() { return rows; }
        public FolderTab.Input model() { return input; }
        public ApplicationContext context() { return services; }
        public ReadOnlyObjectProperty<FolderContents.Row> selection() { return selection.getReadOnlyProperty(); }
        public void attach(FolderTab form, FolderTab.State state) {
            this.form = form;
            this.state = state;
            selection.bind(form.grid.selectedElementProperty());
        }
        public CompletionStage<Void> ready() {
            var loaded = form.grid.loadAsync();
            state.groupingProperty().set(FolderTab.Grouping.of(form.grid.groupingColumns()));
            grouping = state.groupingProperty().subscribe((previous, current) -> {
                if (current != null) form.grid.setGroupingColumns(current.columns);
            });
            return loaded;
        }
        public void showPlaces() {}
        public void searchNow() {}
        public void closeFind() {}
        public void close() {
            grouping.unsubscribe();
            selection.unbind();
            if (form != null) form.grid.close();
        }
    }
}
