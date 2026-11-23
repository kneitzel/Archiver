package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Path;
import java.util.List;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.stage.Window;
import javafx.util.StringConverter;

final class ImportDialog extends Dialog<Boolean> {
    private static final ApplicationContext CONTROLLERS = controllers();

    private final LocalArchive archive;
    private final Path source;
    private final ImportForm.DraftViewModel draft;

    ImportDialog(Window owner, LocalArchive archive, Path source, boolean singleFile,
                 List<Folder> availableFolders, Folder initial) {
        this.archive = archive;
        this.source = source;
        initOwner(owner);
        setTitle(singleFile ? "SingleFile ablegen" : "Datei ablegen");
        setHeaderText(source.getFileName().toString());

        var models = new ViewModelContext();
        try {
            var view = ViewLoader.load(ImportForm.class.getResource("ImportForm.fxml"),
                    new ImportForm.Draft(archive, source, availableFolders, initial), CONTROLLERS, models);
            draft = (ImportForm.DraftViewModel) view.getViewModel();
            var pane = getDialogPane();
            pane.setContent(view.getRoot());
            var file = new ButtonType("Ablegen", ButtonData.OK_DONE);
            pane.getButtonTypes().setAll(file, ButtonType.CANCEL);
            setResultConverter(button -> button == file);
            var submit = pane.lookupButton(file);
            var cancel = pane.lookupButton(ButtonType.CANCEL);
            submit.disableProperty().bind(draft.submitDisabledProperty());
            cancel.disableProperty().bind(draft.busyProperty());
            EventHandler<ActionEvent> submitHandler = event -> {
                event.consume();
                store();
            };
            submit.addEventFilter(ActionEvent.ACTION, submitHandler);
            setOnCloseRequest(event -> {
                if (draft.busyProperty().get()) {
                    event.consume();
                }
            });
            setOnHidden(event -> {
                submit.removeEventFilter(ActionEvent.ACTION, submitHandler);
                submit.disableProperty().unbind();
                cancel.disableProperty().unbind();
                try (models; view) {
                    pane.setContent(null);
                }
            });
        } catch (RuntimeException | Error failure) {
            try {
                models.close();
            } catch (RuntimeException | Error cleanupFailure) {
                if (failure != cleanupFailure) failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private static ApplicationContext controllers() {
        var context = new ApplicationContext(ImportForm.class);
        context.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
        return context;
    }

    private void store() {
        var request = draft.beginImport();
        if (request == null) {
            return;
        }
        var task = new Task<Void>() {
            @Override protected Void call() throws Exception {
                archive.importFile(source, request.folder(), request.name(), request.tags());
                return null;
            }
        };
        task.setOnSucceeded(event -> {
            draft.finishImport();
            setResult(true);
            close();
        });
        task.setOnFailed(event -> draft.failImport(request, task.getException()));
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

    static String display(String path) {
        return path.isEmpty() ? "Archivwurzel" : path;
    }
}
