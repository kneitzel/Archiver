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
    @FXML @Getter(lombok.AccessLevel.PACKAGE) private GridPane form;
    @FXML private ComboBox<Folder> folders;
    @Getter(lombok.AccessLevel.PACKAGE) private DraftViewModel draft;

    @Override
    public void setViewModel(ViewModel viewModel) {
        draft = (DraftViewModel) viewModel;
        ImportDialog.configureFolderPicker(folders, draft.model.folders());
    }

    @FXML
    private void acceptFreeName() {
        draft.acceptFreeName();
    }

    record Draft(LocalArchive archive, Path source, List<Folder> folders, Folder initial) {}

    @Accessors(fluent = true)
    public static final class DraftViewModel extends ViewModel {
        private final Draft model;
        @Getter private final ObjectProperty<Folder> folderProperty = new SimpleObjectProperty<>();
        @Getter private final BooleanProperty suggestionProperty = new SimpleBooleanProperty(true);
        @Getter private final StringProperty nameProperty = new SimpleStringProperty("");
        @Getter private final StringProperty tagsProperty = new SimpleStringProperty("");
        private final ReadOnlyBooleanWrapper busy = new ReadOnlyBooleanWrapper();
        private final ObjectProperty<ImportPreview> preview = new SimpleObjectProperty<>();
        private final StringProperty manualName = new SimpleStringProperty();
        private final StringProperty feedback = new SimpleStringProperty("");
        private boolean updatingName;

        @Getter private final StringBinding targetProperty = Bindings.createStringBinding(() -> {
            var value = preview.get();
            return value == null ? "" : ImportDialog.display(value.folder());
        }, preview);
        @Getter private final BooleanBinding freeNameVisibleProperty = Bindings.createBooleanBinding(
                () -> manualName.get() != null && occupied(preview.get()), manualName, preview);
        @Getter private final BooleanBinding submitDisabledProperty = Bindings.createBooleanBinding(() -> {
            var value = preview.get();
            return busy.get() || value == null || !value.allowed() || value.freeName() == null
                    || freeNameVisibleProperty.get();
        }, busy, preview, freeNameVisibleProperty);
        @Getter private final StringBinding statusProperty = Bindings.createStringBinding(this::status, busy, preview, feedback);

        DraftViewModel(Draft model) {
            super(model);
            this.model = model;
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

        public ReadOnlyBooleanProperty busyProperty() {
            return busy.getReadOnlyProperty();
        }

        PendingImport beginImport() {
            if (submitDisabledProperty.get()) {
                return null;
            }
            var request = new PendingImport(preview.get().folder(), nameProperty.get(),
                    ImportDialog.splitTags(tagsProperty.get()));
            busy.set(true);
            return request;
        }

        void finishImport() {
            busy.set(false);
        }

        void failImport(PendingImport request, Throwable failure) {
            if (request != null) manualName.set(request.name());
            updatePreview(message(failure));
            finishImport();
        }

        private void acceptFreeName() {
            if (freeNameVisibleProperty.get()) {
                nameProperty.set(preview.get().freeName());
            }
        }

        private void updatePreview(String message) {
            var folder = folderProperty.get();
            ImportPreview next = null;
            if (folder != null) {
                try {
                    next = model.archive().previewImport(model.source(), folder.path(),
                            suggestionProperty.get(), manualName.get());
                } catch (IOException | RuntimeException failure) {
                    message = joinMessages(message, message(failure));
                }
            }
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

        private String status() {
            if (busy.get()) {
                return "Datei wird abgelegt …";
            }
            var value = preview.get();
            String text = value == null ? "" : value.message();
            if (occupied(value)) {
                text = joinMessages(text, "Dateiname belegt. Vorschlag: " + value.freeName());
            }
            return joinMessages(feedback.get(), text);
        }

        private static boolean occupied(ImportPreview value) {
            return value != null && value.freeName() != null && !value.name().equals(value.freeName());
        }

        private static String message(Throwable failure) {
            return Objects.toString(failure.getMessage(), failure.toString());
        }

        private static String joinMessages(String first, String second) {
            if (first.isBlank()) return second;
            if (second.isBlank()) return first;
            return first + "\n" + second;
        }
    }

    record PendingImport(String folder, String name, List<String> tags) {}
}
