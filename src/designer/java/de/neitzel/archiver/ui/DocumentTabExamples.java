package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.preview.ExampleWindow;
import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.fx.docking.*;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.*;
import java.io.RandomAccessFile;
import java.util.*;
import java.util.concurrent.*;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.util.Subscription;

/** Two ordinary HTML document tabs with the archive's tag catalogue, isolated in a sample directory. */
public final class DocumentTabExamples implements PreviewProvider<ExampleWindow, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<ExampleWindow> modelType() { return ExampleWindow.class; }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return current archive or preview session
     * @throws Exception if the underlying operation cannot be completed
     */
    public PreviewSession<ExampleWindow, ViewDependencies> open(String id) throws Exception {
        if (!Set.of("archive-window-documents", "archive-window-media", "archive-window-html-error").contains(id)) throw new IllegalArgumentException(id);
        var session = new Session(Files.createTempDirectory("archiver-document-tabs-"));
        try {
            if (!id.equals("archive-window-documents")) {
                session.media = new MediaExampleServer(session::requests);
                session.requests(0);
            }
            if (id.equals("archive-window-html-error")) {
                session.oversized = session.directory.resolve("Uebergrosse-Rechnung.html");
                try (var file = new RandomAccessFile(session.oversized.toFile(), "rw")) {
                    file.setLength(33L * 1024 * 1024);
                }
            }
            for (var sample : DocumentExamples.Sample.values()) session.add(sample);
            return session;
        } catch (Exception | Error failure) {
            session.close();
            throw failure;
        }
    }

    /** Owns the model and lifecycle of one document tab preview session. */
    private static final class Session implements PreviewSession<ExampleWindow, ViewDependencies> {
        /** Filesystem directory on which the operation acts. */
        private final Path directory;
        /** Window that owns the controls or operation. */
        private final ExampleWindow window = new ExampleWindow(this::openTabs);
        /** Application context used to resolve the view and its dependencies. */
        private final ApplicationContext context = new ApplicationContext(ArchiveWindowController.class);
        /** Document or message entries in the current scope. */
        private final Map<String, Entry> entries = new LinkedHashMap<>();
        /** Docking group chosen for document tabs. */
        private final Map<String, DocumentViews.Prepared> documents = new LinkedHashMap<>();
        /** View presenting document metadata and tags. */
        private final List<DocumentDetails> details = new ArrayList<>();
        /** Collection of viewers maintained by document tab preview. */
        private final List<HtmlViewer> viewers = new ArrayList<>();
        /** Observable busy used by document tab preview. */
        private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
        /** Completion signal for ready in document tab preview. */
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        /** Subscription observing completion of the sample document load. */
        private Subscription loads = Subscription.EMPTY;
        /** Archive session or root being accessed. */
        private LocalArchive archive;
        /** Loopback resource server used by the HTML preview documents. */
        private MediaExampleServer media;
        /** Filesystem location of oversized for document tab preview. */
        private Path oversized;

        /**
         * Reflects the local image request count in the window status.
         *
         * @param count number of matching entries
         */
        void requests(int count) { window.statusProperty().set("Lokale Bildanfragen · " + count); }

        /**
         * Initializes the session for document tab preview with the supplied directory.
         *
         * @param directory filesystem directory on which the operation acts
         */
        Session(Path directory) { this.directory = directory; }

        /**
         * Writes a sample document and registers it in the preview session.
         *
         * @param sample fixture document or account selected for the example
         * @throws Exception if the underlying operation cannot be completed
         */
        void add(DocumentExamples.Sample sample) throws Exception {
            var file = sample.write(directory);
            if (media != null && sample == DocumentExamples.Sample.DELIVERY)
                Files.writeString(file, "<img alt='Liefernachweis' src='" + media.image() + "'>", StandardOpenOption.APPEND);
            if (archive == null) archive = LocalArchive.openForBrowsing(directory, true);
            var entry = sample.entry();
            entries.put(entry.name(), entry);
            documents.put(entry.name(), DocumentViews.prepare(archive, entry, null));
        }

        /**
         * Opens a document tab and details model for each registered sample.
         *
         * @param manager docking manager responsible for the active layout
         * @param areas available areas of the window layout
         */
        private void openTabs(DockingManager manager, ArchiveWindowModel.Destinations areas) {
            for (var entry : entries.values()) {
                var editor = new DocumentDetails(archive, entry, busy, this::changeTag);
                var tabView = documents.get(entry.name()).view(editor);
                var viewer = (HtmlViewer) tabView.content().lookup("#html-document");
                viewers.add(viewer);
                if (oversized != null && entry.name().equals(DocumentExamples.Sample.INVOICE.name))
                    attachErrorControls(viewer, directory.resolve(entry.name()));
                loads = loads.and(viewer.loadingProperty().subscribe((old, loading) -> {
                    if (!loading) Platform.runLater(this::checkReady);
                }));
                details.add(editor);
                var tab = new Dockable(new DockableId(entry.name()), tabView.content());
                tab.setTitle(entry.name());
                tab.setOnClosed(() -> {
                    details.remove(editor);
                    tabView.close().run();
                });
                manager.open(tab, DockTarget.area(areas.documents()));
            }
            refreshDetails();
            manager.activate(new DockableId(entries.keySet().iterator().next()));
            Platform.runLater(this::checkReady);
        }

        /**
         * Connects controls used to demonstrate errors in the preview session.
         *
         * @param viewer control rendering the document
         * @param valid whether the observed state passed validation
         */
        private void attachErrorControls(HtmlViewer viewer, Path valid) {
            var loadFailure = new Button("Zu große HTML-Datei laden");
            loadFailure.setId("example-html-fail");
            loadFailure.setOnAction(event -> viewer.load(oversized));
            var loadValid = new Button("Gültige Rechnung laden");
            loadValid.setId("example-html-recover");
            loadValid.setOnAction(event -> viewer.load(valid));
            var state = new Label();
            state.setId("example-html-state");
            state.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(
                    () -> viewer.isLoading() ? "HTML wird geladen …" : viewer.getError() != null
                            ? "Laden fehlgeschlagen" : "HTML bereit", viewer.loadingProperty(), viewer.errorProperty()));
            ((BorderPane) viewer.getParent()).setBottom(new HBox(8, loadFailure, loadValid, state));
        }

        /** Checks that the designer fixture completed its initial state transition. */
        private void checkReady() {
            if (ready.isDone()) return;
            for (var viewer : viewers) {
                if (viewer.isLoading()) return;
                if (viewer.getError() != null) {
                    ready.completeExceptionally(viewer.getError());
                    return;
                }
            }
            ready.complete(null);
        }

        /**
         * Applies an add or remove operation to the selected document's tags.
         *
         * @param editor control or model used to edit the selected item
         * @param tag label to assign, find or remove
         * @param add whether to add the tag instead of removing it
         */
        private void changeTag(DocumentDetails editor, String tag, boolean add) {
            var entry = editor.entry();
            entries.put(entry.name(), DocumentExamples.changeTag(entry, tag, add));
            refreshDetails();
            if (add) editor.clearInput();
        }

        /** Recomputes known tags and refreshes the open example detail views. */
        private void refreshDetails() {
            var known = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            entries.values().forEach(entry -> known.addAll(entry.tags()));
            details.forEach(editor -> editor.update(entries.get(editor.entry().name()), known, true, busy));
        }

        /**
         * Supplies the example model used by the preview.
         *
         * @return window that owns the controls or operation
         */
        public ExampleWindow model() { return window; }
        /**
         * Supplies the dependency context used to load the example FXML.
         *
         * @return application context used to resolve the view and its dependencies
         */
        public ViewDependencies context() { return ArchiveViews.dependencies(context); }
        /**
         * Signals that the example view can be inspected by the designer.
         *
         * @return condition indicating the initial view is ready
         */
        public CompletionStage<Void> ready() { return ready; }

        /**
         * Ends the example session and releases its owned resources.
         *
         * @throws Exception if the underlying operation cannot be completed
         */
        public void close() throws Exception {
            ready.cancel(false);
            loads.unsubscribe();
            if (media != null) media.close();
            try {
                window.releaseWindowControls();
                if (archive != null) archive.close();
            } finally {
                try (var files = Files.list(directory)) {
                    for (var file : files.toList()) Files.delete(file);
                }
                Files.delete(directory);
            }
        }
    }
}
