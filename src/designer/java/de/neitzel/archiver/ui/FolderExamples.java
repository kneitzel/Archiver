package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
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
public final class FolderExamples implements PreviewProvider<FolderTab.Input, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<FolderTab.Input> modelType() { return FolderTab.Input.class; }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return the disposable session for the requested designer example
     */
    public PreviewSession<FolderTab.Input, ViewDependencies> open(String id) {
        if (!List.of("archive-folder", "folder-groups").contains(id)) throw new IllegalArgumentException("Unknown example " + id);
        return new Session(id);
    }

    /** Owns the model and lifecycle of one folder preview session. */
    private static final class Session implements FolderTab.Owner, PreviewSession<FolderTab.Input, ViewDependencies> {
        /** Rows in the order supplied by the caller. */
        private final ObservableList<FolderContents.Row> rows;

        /**
         * Initializes the session for folder preview with the supplied id.
         *
         * @param id identifier of the requested designer example
         */
        Session(String id) {
            rows = id.equals("folder-groups") ? FXCollections.observableArrayList(
                    row("1", "README", "/", "Ohne Endung", "", ""),
                    row("2", "Brief.txt", "Post/Eingang", "Text", "", ""),
                    row("3", "Antwort.txt", "Post/Eingang West", "Text", "", ""),
                    row("4", "Index", "Post", "Ohne Endung", "", "")) : FXCollections.observableArrayList(
                row("042", "Musterrechnung.pdf", "Rechnungen", "PDF", "bezahlt", "Rechnung RE-2026-042"),
                row("043", "Lieferbrief.txt", "Post", "Text", "Eingang", "Lieferung im November"));
        }

        /** Source text, stream or form data to consume. */
        private final FolderTab.Input input = new FolderTab.Input(this, new SimpleBooleanProperty(false));
        /** Application context supplying dependencies for the example session. */
        private final ApplicationContext services = new ApplicationContext(FolderTab.class);
        /** Observable selection used by folder preview. */
        private final ReadOnlyObjectWrapper<FolderContents.Row> selection = new ReadOnlyObjectWrapper<>();
        /** Bound FXML form receiving updates from the current model. */
        private FolderTab form;
        /** State captured for subsequent processing. */
        private FolderTab.State state;
        /** Grid column used to group related rows. */
        private Subscription grouping = Subscription.EMPTY;

        /**
         * Builds a sample folder-grid row with the requested name and extension.
         *
         * @param id identifier of the requested designer example
         * @param name name used to register, select or present the item
         * @param folder folder within the current archive or mailbox scope
         * @param type type name or format discriminator
         * @param tag label to assign, find or remove
         * @param snippet excerpt surrounding the search match
         * @return row containing the resolved archive metadata
         */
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

        /**
         * Returns rows in the order supplied by the caller for folder preview.
         *
         * @return rows in the order supplied by the caller for folder preview
         */
        public ObservableList<FolderContents.Row> rows() { return rows; }
        /**
         * Supplies the example model used by the preview.
         *
         * @return source text, stream or form data to consume
         */
        public FolderTab.Input model() { return input; }
        /**
         * Supplies the dependency context used to load the example FXML.
         *
         * @return services
         */
        public ViewDependencies context() { return ArchiveViews.dependencies(services); }
        /**
         * Returns observable get read only exposed to the view for folder preview.
         *
         * @return observable get read only exposed to the view for folder preview
         */
        public ReadOnlyObjectProperty<FolderContents.Row> selection() { return selection.getReadOnlyProperty(); }
        /**
         * Binds the preview selection to the folder form's grid.
         *
         * @param form loaded FXML form being connected to its model
         * @param state state captured for subsequent processing
         */
        public void attach(FolderTab form, FolderTab.State state) {
            this.form = form;
            this.state = state;
            selection.bind(form.grid.selectedElementProperty());
        }
        /**
         * Signals that the example view can be inspected by the designer.
         *
         * @return loaded
         */
        public CompletionStage<Void> ready() {
            var loaded = form.grid.loadAsync();
            state.groupingProperty().set(FolderTab.Grouping.of(form.grid.groupingColumns()));
            grouping = state.groupingProperty().subscribe((previous, current) -> {
                if (current != null) form.grid.setGroupingColumns(current.columns);
            });
            return loaded;
        }
        /** Accepts the optional places action in the static folder preview. */
        public void showPlaces() {}
        /** Runs the folder search immediately with its current inputs. */
        public void searchNow() {}
        /** Closes the find controls and returns to browsing. */
        public void closeFind() {}
        /** Ends the example session and releases its owned resources. */
        public void close() {
            grouping.unsubscribe();
            selection.unbind();
            if (form != null) form.grid.close();
        }
    }
}
