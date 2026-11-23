package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.ImportPreview;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import javafx.beans.InvalidationListener;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.stage.Window;
import javafx.util.StringConverter;

final class ImportDialog extends Dialog<Boolean> {
    static final String FXML_PILOT = "archiver.fxmlImportPilot";

    private final LocalArchive archive;
    private final Path source;
    private final ImportForm.Draft draft = new ImportForm.Draft();
    private final BooleanProperty ready = new SimpleBooleanProperty();
    private ImportPreview preview;
    private String manualName;
    private boolean updating;

    ImportDialog(Window owner, LocalArchive archive, Path source, boolean singleFile,
                 List<Folder> availableFolders, Folder initial) {
        this.archive = archive;
        this.source = source;
        initOwner(owner);
        setTitle(singleFile ? "SingleFile ablegen" : "Datei ablegen");
        setHeaderText(source.getFileName().toString());

        var pane = getDialogPane();
        boolean pilot = Boolean.getBoolean(FXML_PILOT);
        pane.setContent(pilot
                ? ImportForm.load(draft, availableFolders)
                : ImportForm.build(draft, availableFolders));
        draft.folderProperty().set(initial);

        var file = new ButtonType("Ablegen", ButtonData.OK_DONE);
        pane.getButtonTypes().setAll(file, ButtonType.CANCEL);
        setResultConverter(button -> button == file);
        var submit = pane.lookupButton(file);
        submit.disableProperty().bind(ready.not().or(draft.busyProperty()));
        submit.addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            store();
        });
        pane.lookupButton(ButtonType.CANCEL).disableProperty().bind(draft.busyProperty());
        setOnCloseRequest(event -> {
            if (draft.busyProperty().get()) {
                event.consume();
            }
        });

        ChangeListener<String> nameChanged = (property, before, after) -> {
            if (!updating) {
                manualName = after;
                updatePreview();
            }
        };
        InvalidationListener placementChanged = property -> updatePreview();
        draft.nameProperty().addListener(nameChanged);
        draft.folderProperty().addListener(placementChanged);
        draft.suggestionProperty().addListener(placementChanged);
        setOnHidden(event -> {
            draft.nameProperty().removeListener(nameChanged);
            draft.folderProperty().removeListener(placementChanged);
            draft.suggestionProperty().removeListener(placementChanged);
            if (pilot) {
                // 1.0.3 retains the draft and its bindings. Detach the form from the dialog.
                pane.setContent(null);
            }
        });
        updatePreview();
    }

    private void updatePreview() {
        preview = null;
        ready.set(false);
        draft.statusProperty().set("");
        draft.targetProperty().set("");
        draft.offerFreeName(null);
        var folder = draft.folderProperty().get();
        if (folder == null) {
            return;
        }
        try {
            preview = archive.previewImport(source, folder.path(), draft.suggestionProperty().get(), manualName);
            draft.targetProperty().set(display(preview.folder()));
            if (manualName == null) {
                updating = true;
                try {
                    draft.nameProperty().set(preview.freeName() == null ? preview.name() : preview.freeName());
                } finally {
                    updating = false;
                }
            }
            boolean occupied = preview.freeName() != null && !preview.name().equals(preview.freeName());
            String message = preview.message();
            if (occupied) {
                message += (message.isEmpty() ? "" : "\n") + "Dateiname belegt. Vorschlag: " + preview.freeName();
            }
            draft.statusProperty().set(message);
            boolean needsFreeName = occupied && manualName != null;
            draft.offerFreeName(needsFreeName ? preview.freeName() : null);
            ready.set(preview.allowed() && preview.freeName() != null && !needsFreeName);
        } catch (Exception failure) {
            draft.statusProperty().set(Objects.toString(failure.getMessage(), failure.toString()));
        }
    }

    private void store() {
        if (draft.busyProperty().get() || !ready.get() || preview == null) {
            return;
        }
        var folder = preview.folder();
        var fileName = draft.nameProperty().get();
        var selectedTags = splitTags(draft.tagsProperty().get());
        draft.busyProperty().set(true);
        draft.statusProperty().set("Datei wird abgelegt …");
        var task = new Task<Void>() {
            @Override protected Void call() throws Exception {
                archive.importFile(source, folder, fileName, selectedTags);
                return null;
            }
        };
        task.setOnSucceeded(event -> {
            draft.busyProperty().set(false);
            setResult(true);
            close();
        });
        task.setOnFailed(event -> {
            draft.busyProperty().set(false);
            manualName = fileName;
            updatePreview();
            var failure = task.getException();
            var message = Objects.toString(failure.getMessage(), failure.toString());
            var currentStatus = draft.statusProperty().get();
            draft.statusProperty().set(message + (currentStatus.isBlank() ? "" : "\n" + currentStatus));
        });
        Thread.ofVirtual().name("archiver-import").start(task);
    }

    static ComboBox<Folder> folderPicker(List<Folder> values, Folder selected) {
        var choices = new ComboBox<Folder>();
        configureFolderPicker(choices, values);
        choices.setValue(selected);
        return choices;
    }

    static void configureFolderPicker(ComboBox<Folder> choices, List<Folder> values) {
        choices.getItems().setAll(values);
        choices.setConverter(new StringConverter<>() {
            @Override public String toString(Folder folder) {
                return folder == null ? "" : display(folder.path());
            }
            @Override public Folder fromString(String text) {
                throw new UnsupportedOperationException();
            }
        });
        choices.setMaxWidth(Double.MAX_VALUE);
    }

    static List<String> splitTags(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(tag -> !tag.isEmpty()).toList();
    }

    private static String display(String path) {
        return path.isEmpty() ? "Archivwurzel" : path;
    }
}
