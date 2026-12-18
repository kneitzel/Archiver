package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import java.util.concurrent.CompletionStage;

/** Each import draft sees its own real source, archive folders and occupied destination name. */
public final class ImportExamples implements PreviewProvider<ImportForm.Draft, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<ImportForm.Draft> modelType() { return ImportForm.Draft.class; }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return the disposable session for the requested designer example
     * @throws Exception if the underlying operation cannot be completed
     */
    public PreviewSession<ImportForm.Draft, ViewDependencies> open(String id) throws Exception {
        if (!List.of("import-free", "import-collision", "import-busy", "import-retry").contains(id)) {
            throw new IllegalArgumentException("Unknown import example " + id);
        }
        Path directory = Files.createTempDirectory("archiver-import-preview-");
        LocalArchive archive = null;
        try {
            var root = Files.createDirectory(directory.resolve("Archiv"));
            var receipts = Files.createDirectory(root.resolve("Belege"));
            Files.writeString(receipts.resolve("Rechnung.md"), "Bereits archiviert");
            var source = Files.writeString(directory.resolve("Rechnung.md"), "Neuer Beleg");
            archive = LocalArchive.openForBrowsing(root, !id.equals("import-retry"));
            var listing = archive.readFolder("");
            var folders = List.of(listing.folder(), listing.directories().getFirst());
            var initial = folders.get((id.equals("import-collision") || id.equals("import-retry")) ? 1 : 0);
            return new Session(id, directory, new ImportForm.Draft(archive, source, folders, initial),
                    new ImportContext());
        } catch (Exception failure) {
            try {
                try {
                    if (archive != null) archive.close();
                } finally {
                    deleteDirectory(directory);
                }
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * Owns the model and lifecycle of one import preview session.
     *
     * @param id identifier of the requested designer example
     * @param directory filesystem directory on which the operation acts
     * @param model editable import or connection draft
     * @param services application context used to resolve the view and its dependencies
     */
    private record Session(String id, Path directory, ImportForm.Draft model, ImportContext services)
            implements PreviewSession<ImportForm.Draft, ViewDependencies> {
        /**
         * Initializes the session for import preview with the supplied id.
         *
         * @param id identifier of the requested designer example
         * @param directory filesystem directory on which the operation acts
         * @param model model presented by the current view
         * @param services application context used to resolve the view and its dependencies
         */
        private Session {
            if (id.equals("import-retry")) services.retry = new RetryScenario(model);
        }
        /** {@inheritDoc} */
        @Override public ViewDependencies context() { return ArchiveViews.dependencies(services); }

        /**
         * Signals that the example view can be inspected by the designer.
         *
         * @return completion signal for the requested view lifecycle transition
         */
        public CompletionStage<Void> ready() {
            var draft = services.form.getDraft();
            if (id.equals("import-collision")) {
                // Re-enter the occupied name even when the initial suggestion is still pending.
                draft.nameProperty().set("");
                draft.nameProperty().set(model.source().getFileName().toString());
            }
            if (id.equals("import-busy") && draft.beginImport() == null) {
                throw new IllegalStateException("Expected an available import destination");
            }
            if (services.retry != null) services.retry.attach(services.form);
            return CompletableFuture.completedFuture(null);
        }

        /**
         * Ends the example session and releases its owned resources.
         *
         * @throws Exception if the underlying operation cannot be completed
         */
        public void close() throws Exception {
            try (var archive = model.archive(); var retry = services.retry) {
                // Close the dialog and worker while the sample archive is still open.
            } finally {
                deleteDirectory(directory);
            }
        }
    }

    /** The managed View creates a fresh controller in this session's context. */
    private static final class ImportContext extends ApplicationContext {
        /** Bound FXML form receiving updates from the current model. */
        private ImportForm form;
        /** Scenario that controls failure and release of the sample import. */
        private RetryScenario retry;

        /** Initializes the import context for import preview. */
        ImportContext() { super(ImportForm.class); }

        /** {@inheritDoc} */
        @Override
        public <T> T createComponent(Class<? extends T> type) {
            T component = super.createComponent(type);
            if (component instanceof ImportForm created) form = created;
            return component;
        }
    }

    /** Pauses the real import task until the preview operator chooses how to continue. */
    private static final class RetryScenario implements AutoCloseable {
        /** Bound model providing data and callbacks for the current view. */
        private final ImportForm.Draft model;
        /** Executor for background import preview work. */
        private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();
        /** Control used to display or edit inventory in import preview. */
        private final Label inventory = new Label();
        /** Control used to display or edit launch in import preview. */
        private final Button launch = new Button("Ablagedialog öffnen");
        /** Control used to display or edit fail in import preview. */
        private final Button fail = new Button("Quelldatei für Auftrag ausblenden");
        /** Control used to display or edit run in import preview. */
        private final Button run = new Button("Auftrag ausführen");
        /** Dialog associated with the current view. */
        private ImportDialog dialog;
        /** Import task held until the retry preview releases it. */
        private Runnable queued;

        /**
         * Initializes the retry scenario for import preview with the supplied model.
         *
         * @param model editable import or connection draft
         */
        RetryScenario(ImportForm.Draft model) {
            this.model = model;
        }

        /**
         * Installs the retry scenario controls and connects them to the managed draft.
         *
         * @param form loaded FXML form being connected to its model
         */
        void attach(ImportForm form) {
            launch.setId("example-import-open");
            inventory.setId("example-import-inventory");
            fail.setId("example-import-fail");
            run.setId("example-import-run");
            launch.setOnAction(event -> openDialog(form));
            form.getForm().add(new HBox(8, launch, inventory), 0, 7, 2, 1);
            updateInventory();
        }

        /**
         * Opens the import dialog or returns focus to the existing preview dialog.
         *
         * @param form loaded FXML form being connected to its model
         */
        private void openDialog(ImportForm form) {
            if (dialog != null && dialog.isShowing()) return;
            dialog = new ImportDialog(form.getForm().getScene().getWindow(), model.archive(), model.source(),
                    false, model.folders(), model.initial(), task -> {
                        queued = task;
                        setReleaseDisabled(false);
                    });
            setReleaseDisabled(true);
            fail.setOnAction(event -> release(true));
            run.setOnAction(event -> release(false));
            dialog.getDialogPane().setHeader(new HBox(8, fail, run));
            dialog.getDialogPane().getContent().disableProperty().addListener((property, before, busy) -> {
                if (!busy) updateInventory();
            });
            dialog.resultProperty().addListener((property, before, after) -> {
                if (Boolean.TRUE.equals(after)) launch.setDisable(true);
            });
            dialog.show();
        }

        /** Updates the preview inventory after an example file operation. */
        private void updateInventory() {
            try {
                var entries = model.archive().refresh().entries();
                String names = String.join(" · ", entries.stream()
                        .map(entry -> entry.path() + (entry.tags().isEmpty() ? "" : " [" + String.join(", ", entry.tags()) + "]"))
                        .sorted().toList());
                inventory.setText(entries.size() + (entries.size() == 1 ? " Beleg · " : " Belege · ") + names);
            } catch (Exception failure) {
                inventory.setText(failure.getMessage());
            }
        }

        /**
         * Updates availability of the example release action.
         *
         * @param disabled whether the associated action must be disabled
         */
        private void setReleaseDisabled(boolean disabled) {
            fail.setDisable(disabled);
            run.setDisable(disabled);
        }

        /**
         * Releases the queued import operation so the example can continue.
         *
         * @param failImport whether to exercise the fixture's failure path
         */
        private void release(boolean failImport) {
            var task = queued;
            if (task == null) return;
            queued = null;
            setReleaseDisabled(true);
            try {
                var source = model.source();
                var held = source.resolveSibling("Ausgeblendete Rechnung.md");
                if (failImport && Files.exists(source)) Files.move(source, held);
                else if (!failImport && Files.exists(held)) Files.move(held, source);
            } catch (IOException failure) {
                queued = task;
                setReleaseDisabled(false);
                throw new java.io.UncheckedIOException(failure);
            }
            worker.execute(task);
        }

        /** {@inheritDoc} */
        @Override public void close() {
            queued = null;
            if (dialog != null && dialog.isShowing()) {
                dialog.setOnCloseRequest(null);
                dialog.close();
            }
            worker.close();
        }
    }

    /**
     * Removes the temporary directory owned by this example.
     *
     * @param directory filesystem directory on which the operation acts
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void deleteDirectory(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
