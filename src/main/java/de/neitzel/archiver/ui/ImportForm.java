package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.ImportPreview;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.binding.StringBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.layout.GridPane;
import lombok.Getter;
import lombok.experimental.Accessors;

/** Connects the FXML controls to one import draft. */
@Singleton
@ViewModelClass(ImportForm.DraftViewModel.class)
public final class ImportForm implements HasViewModel {

    /** Creates an instance of {@code ImportForm}. */
    public ImportForm() {}

    /** Bound FXML form receiving updates from the current model. */
    @FXML @Getter(lombok.AccessLevel.PACKAGE) private GridPane form;
    /** FXML combo box for folders in the import form view. */
    @FXML private ComboBox<Folder> folders;
    /** Editable parameters awaiting validation or acceptance. */
    @Getter(lombok.AccessLevel.PACKAGE) private DraftViewModel draft;

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        draft = (DraftViewModel) viewModel;
        ImportDialog.configureFolderPicker(folders, draft.model.folders());
    }

    /** Copies the collision-free suggestion into the editable filename field. */
    @FXML
    private void acceptFreeName() {
        draft.acceptFreeName();
    }

    /**
     * Archive, input file and destination choices for a pending import.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param source filesystem path supplying the document to process
     * @param folders folder names or records in the current scope
     * @param initial initial value used to populate the view
     */
    record Draft(LocalArchive archive, Path source, List<Folder> folders, Folder initial) {}

    /** Validates the editable placement draft and exposes its busy state and command availability. */
    @Accessors(fluent = true)
    public static final class DraftViewModel extends ViewModel {
        /** Bound model providing data and callbacks for the current view. */
        private final Draft model;
        /** Observable folder bound by the import form view. */
        @Getter private final ObjectProperty<Folder> folderProperty = new SimpleObjectProperty<>();
        /** Observable suggestion bound by the import form view. */
        @Getter private final BooleanProperty suggestionProperty = new SimpleBooleanProperty(true);
        /** Observable name bound by the import form view. */
        @Getter private final StringProperty nameProperty = new SimpleStringProperty("");
        /** Observable tags bound by the import form view. */
        @Getter private final StringProperty tagsProperty = new SimpleStringProperty("");
        /** Keeps placement controls disabled until the active import reports completion or failure. */
        private final ReadOnlyBooleanWrapper importInProgress = new ReadOnlyBooleanWrapper();
        /** Observable preview used by import form. */
        private final ObjectProperty<ImportPreview> preview = new SimpleObjectProperty<>();
        /** Observable manual name used by import form. */
        private final StringProperty manualName = new SimpleStringProperty();
        /** Observable feedback used by import form. */
        private final StringProperty feedback = new SimpleStringProperty("");
        /** Whether updating name applies to the current import form. */
        private boolean updatingName;
        /** Latest rule check for the current text and destination. */
        private long revision;
        /** Replaces queued checks while the user is typing. */
        private final javafx.animation.PauseTransition validation =
                new javafx.animation.PauseTransition(javafx.util.Duration.millis(80));

        /** Observable target bound by the import form view. */
        @Getter private final StringBinding targetProperty = Bindings.createStringBinding(() -> {
            var value = preview.get();
            return value == null ? "" : ImportDialog.display(value.folder());
        }, preview);
        /** Observable free name visible bound by the import form view. */
        @Getter private final BooleanBinding freeNameVisibleProperty = Bindings.createBooleanBinding(
                () -> manualName.get() != null && occupied(preview.get()), manualName, preview);
        /** Observable submit disabled bound by the import form view. */
        @Getter private final BooleanBinding submitDisabledProperty = Bindings.createBooleanBinding(() -> {
            var value = preview.get();
            return importInProgress.get() || value == null || !value.allowed() || value.freeName() == null
                    || freeNameVisibleProperty.get();
        }, importInProgress, preview, freeNameVisibleProperty);
        /** Observable status bound by the import form view. */
        @Getter private final StringBinding statusProperty = Bindings.createStringBinding(this::status, importInProgress, preview, feedback);

        /**
         * Initializes the draft view model for import form with the supplied model.
         *
         * @param model editable import or connection draft
         */
        DraftViewModel(Draft model) {
            super(model);
            this.model = model;
            updatingName = true;
            nameProperty.set(model.source().getFileName().toString());
            updatingName = false;
            folderProperty.set(model.initial());
            nameProperty.addListener((property, before, after) -> {
                if (!updatingName) {
                    manualName.set(after);
                    updatePreview("");
                }
            });
            folderProperty.addListener((property, before, after) -> updatePreview(""));
            suggestionProperty.addListener((property, before, after) -> updatePreview(""));
            updatePreview("");
        }

        /**
         * Exposes observable busy for bindings in import form.
         *
         * @return the observable busy used by the view
         */
        public ReadOnlyBooleanProperty busyProperty() {
            return importInProgress.getReadOnlyProperty();
        }

        /**
         * Captures the accepted draft and marks the form busy.
         *
         * @return destination and tags captured from the accepted import draft
         */
        PendingImport beginImport() {
            if (submitDisabledProperty.get()) {
                return null;
            }
            var request = new PendingImport(preview.get().folder(), nameProperty.get(),
                    ImportDialog.splitTags(tagsProperty.get()));
            importInProgress.set(true);
            return request;
        }

        /** Completes the active import and updates form availability. */
        void finishImport() {
            importInProgress.set(false);
        }

        /**
         * Keeps the draft available after a failed placement and displays its error.
         *
         * @param request request values supplied by the caller
         * @param failure error to report or callback receiving a failure
         */
        void failImport(PendingImport request, Throwable failure) {
            if (request != null) manualName.set(request.name());
            updatePreview(message(failure));
            finishImport();
        }

        /** Copies the collision-free suggestion into the editable filename field. */
        private void acceptFreeName() {
            if (freeNameVisibleProperty.get()) {
                nameProperty.set(preview.get().freeName());
            }
        }

        /**
         * Recomputes the proposed path, collision and rule feedback.
         *
         * @param message message being processed or text displayed to the user
         */
        private void updatePreview(String message) {
            long request = ++revision;
            var folder = folderProperty.get();
            boolean suggest = suggestionProperty.get();
            String manual = manualName.get();
            preview.set(null);
            feedback.set(message);
            validation.stop();
            if (folder == null) return;
            validation.setOnFinished(event -> Thread.ofVirtual().name("archiver-import-preview").start(() -> {
                try {
                    var next = model.archive().previewImport(model.source(), folder.path(), suggest, manual);
                    javafx.application.Platform.runLater(() -> {
                        if (request == revision) applyPreview(next, message);
                    });
                } catch (IOException | RuntimeException failure) {
                    javafx.application.Platform.runLater(() -> {
                        if (request == revision) applyPreview(null, joinMessages(message, message(failure)));
                    });
                }
            }));
            validation.playFromStart();
        }

        /** Discards queued or obsolete rule checks. */
        void stopValidation() {
            revision++;
            validation.stop();
        }

        /** Applies the latest validation result without replacing a manual name.
         * @param next checked suggestion
         * @param message additional diagnostic
         */
        private void applyPreview(ImportPreview next, String message) {
            if (next != null && manualName.get() == null) {
                updatingName = true;
                try {
                    nameProperty.set(next.freeName() == null ? next.name() : next.freeName());
                } finally {
                    updatingName = false;
                }
            }
            preview.set(next);
            feedback.set(message);
        }

        /**
         * Formats the current draft status, including active placement work.
         *
         * @return the current draft status, including active placement work
         */
        private String status() {
            if (importInProgress.get()) {
                return "Datei wird abgelegt …";
            }
            var value = preview.get();
            String text = value == null ? "" : value.message();
            if (occupied(value)) {
                text = joinMessages(text, "Dateiname belegt. Vorschlag: " + value.freeName());
            }
            return joinMessages(feedback.get(), text);
        }

        /**
         * Detects a collision by comparing the proposed filename with its available alternative.
         *
         * @param value latest validated placement suggestion
         * @return true if a different filename is needed to avoid a collision
         */
        private static boolean occupied(ImportPreview value) {
            return value != null && value.freeName() != null && !value.name().equals(value.freeName());
        }

        /**
         * Formats an import failure for display even when it has no message.
         *
         * @param failure error to report or callback receiving a failure
         * @return error text suitable for the import status display
         */
        private static String message(Throwable failure) {
            return Objects.toString(failure.getMessage(), failure.toString());
        }

        /**
         * Combines validation messages for display in the import form.
         *
         * @param first first candidate in the comparison
         * @param second second candidate in the comparison
         * @return second candidate in the comparison
         */
        private static String joinMessages(String first, String second) {
            if (first.isBlank()) return second;
            if (second.isBlank()) return first;
            return first + "\n" + second;
        }
    }

    /**
     * Accepted placement and labels captured before starting the file copy.
     *
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @param tags labels associated with the document
     */
    record PendingImport(String folder, String name, List<String> tags) {}
}
