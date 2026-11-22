package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.ImportPreview;
import java.nio.file.Path;
import java.util.List;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.stage.Window;
import javafx.util.StringConverter;

final class ImportDialog extends Dialog<Boolean> {
    private final LocalArchive archive;
    private final Path source;
    private final ComboBox<Folder> folders;
    private final TextField name = new TextField();
    private final TextField tags = new TextField();
    private final CheckBox suggestion = new CheckBox("Unterordnervorschlag aus Namensregeln anwenden");
    private final Label target = new Label();
    private final Label status = new Label();
    private final Button useFreeName = new Button("Freien Namen übernehmen");
    private final ButtonType file = new ButtonType("Ablegen", ButtonData.OK_DONE);
    private ImportPreview preview;
    private String manualName;
    private boolean updating;
    private boolean busy;

    ImportDialog(Window owner, LocalArchive archive, Path source, boolean singleFile,
                 List<Folder> availableFolders, Folder initial) {
        this.archive = archive;
        this.source = source;
        initOwner(owner);
        setTitle(singleFile ? "SingleFile ablegen" : "Datei ablegen");
        setHeaderText(source.getFileName().toString());
        folders = folderPicker(availableFolders, initial);

        status.setWrapText(true);
        status.setMaxWidth(455);
        tags.setPromptText("Tags, durch Kommas getrennt");
        suggestion.setSelected(true);
        useFreeName.setOnAction(event -> {
            if (preview != null) {
                name.setText(preview.freeName());
            }
        });
        var form = new GridPane();
        form.setPadding(new Insets(8));
        form.setHgap(12);
        form.setVgap(9);
        form.addRow(0, new Label("Ordner"), folders);
        form.add(suggestion, 1, 1);
        form.addRow(2, new Label("Endgültiges Ziel"), target);
        form.addRow(3, new Label("Dateiname"), name);
        form.add(useFreeName, 1, 4);
        form.addRow(5, new Label("Tags"), tags);
        form.add(status, 1, 6);
        GridPane.setHgrow(folders, Priority.ALWAYS);
        form.setMinWidth(560);

        var pane = getDialogPane();
        pane.setContent(form);
        pane.getButtonTypes().setAll(file, ButtonType.CANCEL);
        pane.lookupButton(file).addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            store();
        });
        setOnCloseRequest(event -> {
            if (busy) {
                event.consume();
            }
        });
        name.textProperty().addListener((property, before, after) -> {
            if (!updating) {
                manualName = after;
                updatePreview();
            }
        });
        folders.valueProperty().addListener((property, before, after) -> updatePreview());
        suggestion.selectedProperty().addListener((property, before, after) -> updatePreview());
        updatePreview();
    }

    private void updatePreview() {
        setError("");
        try {
            if (folders.getValue() == null) {
                return;
            }
            preview = archive.previewImport(source, folders.getValue().path(), suggestion.isSelected(), manualName);
            target.setText(display(preview.folder()));
            if (manualName == null) {
                updating = true;
                name.setText(preview.freeName() == null ? preview.name() : preview.freeName());
                updating = false;
            }
            boolean occupied = preview.freeName() != null && !preview.name().equals(preview.freeName());
            String message = preview.message();
            if (occupied) {
                message += (message.isEmpty() ? "" : "\n") + "Dateiname belegt. Vorschlag: " + preview.freeName();
            }
            status.setText(message);
            setFreeNameButton(occupied && manualName != null);
            getDialogPane().lookupButton(file).setDisable(!preview.allowed()
                    || preview.freeName() == null || (occupied && manualName != null));
        } catch (Exception e) {
            setError(e.getMessage());
        }
    }

    private void store() {
        if (busy || preview == null) {
            return;
        }
        var folder = preview.folder();
        var fileName = name.getText();
        var selectedTags = splitTags(tags.getText());
        enableControls(false);
        status.setText("Datei wird abgelegt …");
        var task = new Task<Void>() {
            @Override protected Void call() throws Exception {
                archive.importFile(source, folder, fileName, selectedTags);
                return null;
            }
        };
        task.setOnSucceeded(event -> {
            busy = false;
            setResult(true);
            close();
        });
        task.setOnFailed(event -> {
            enableControls(true);
            manualName = fileName;
            updatePreview();
            status.setText(task.getException().getMessage()
                    + (status.getText().isBlank() ? "" : "\n" + status.getText()));
        });
        Thread.ofVirtual().name("archiver-import").start(task);
    }

    private void enableControls(boolean enable) {
        busy = !enable;
        folders.setDisable(!enable);
        name.setDisable(!enable);
        tags.setDisable(!enable);
        suggestion.setDisable(!enable);
        useFreeName.setDisable(!enable);
        getDialogPane().lookupButton(file).setDisable(!enable);
        getDialogPane().lookupButton(ButtonType.CANCEL).setDisable(!enable);
    }

    private void setError(String message) {
        preview = null;
        status.setText(message);
        target.setText("");
        setFreeNameButton(false);
        getDialogPane().lookupButton(file).setDisable(true);
    }

    private void setFreeNameButton(boolean visible) {
        useFreeName.setManaged(visible);
        useFreeName.setVisible(visible);
    }

    static ComboBox<Folder> folderPicker(List<Folder> values, Folder selected) {
        var choices = new ComboBox<Folder>();
        choices.getItems().setAll(values);
        choices.setConverter(new StringConverter<>() {
            @Override public String toString(Folder folder) {
                return folder == null ? "" : display(folder.path());
            }
            @Override public Folder fromString(String text) {
                throw new UnsupportedOperationException();
            }
        });
        choices.setValue(selected);
        choices.setMaxWidth(Double.MAX_VALUE);
        return choices;
    }

    static List<String> splitTags(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(tag -> !tag.isEmpty()).toList();
    }

    private static String display(String path) {
        return path.isEmpty() ? "Archivwurzel" : path;
    }
}
