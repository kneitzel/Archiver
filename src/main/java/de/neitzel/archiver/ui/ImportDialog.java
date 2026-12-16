package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.view.AsyncCommand;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executor;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ChangeListener;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javafx.util.StringConverter;

/** Creates and displays an import draft and executes accepted file placement in the background. */
final class ImportDialog extends Dialog<Boolean> {
    /** Controllers used by import dialog. */
    private static final ApplicationContext CONTROLLERS = controllers();

    /** Editable parameters awaiting validation or acceptance. */
    private final ImportForm.DraftViewModel draft;
    /** Current work or input awaiting completion. */
    private ImportForm.PendingImport pending;
    /** Guard shared by the submit button and the command. */
    private final javafx.beans.property.SimpleBooleanProperty verified = new javafx.beans.property.SimpleBooleanProperty(true);
    /** Final cancellation check on the worker. */
    private Runnable checkSession = () -> {};

    /** Notifies a closing session even when the import fails and the draft stays open.
     * @param callback continuation after a write
     */
    void onWriteFinished(Runnable callback) {
        draft.busyProperty().addListener((observable, old, busy) -> { if (!busy) callback.run(); });
    }

    /** Adds newly discovered destinations without discarding a draft.
     * @param available verified or newly listed folders
     */
    void destinations(List<Folder> available) {
        if (draft.busyProperty().get()) return;
        @SuppressWarnings("unchecked")
        var picker = (ComboBox<Folder>) getDialogPane().lookup("#folders");
        if (picker == null || picker.getItems().equals(available)) return;
        var current = picker.getValue();
        picker.getItems().setAll(available);
        if (current != null) picker.setValue(available.stream().filter(folder -> folder.path().equals(current.path()))
                .findFirst().orElse(null));
    }

    /** Allows editing while the catalog is incomplete and holds submission until verification.
     * @param ready session permission
     * @param check cancellation guard
     * @param busy tracks the critical write
     */
    void guard(javafx.beans.binding.BooleanBinding ready, Runnable check, javafx.beans.property.BooleanProperty busy) {
        initModality(javafx.stage.Modality.NONE);
        checkSession = check;
        verified.bind(ready);
        var title = getHeaderText();
        headerTextProperty().bind(Bindings.when(verified).then(title).otherwise(title + " · Zielprüfung ausstehend"));
        draft.busyProperty().addListener((observable, old, active) -> busy.set(active));
    }


    /**
     * Initializes the import dialog with the supplied owner.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param archive open document archive supplying the inventory and catalog
     * @param source filesystem path supplying the document to process
     * @param singleFile source exported by SingleFile
     * @param availableFolders archive folders eligible as import destinations
     * @param initial initial value used to populate the view
     */
    ImportDialog(Window owner, LocalArchive archive, Path source, boolean singleFile,
                 List<Folder> availableFolders, Folder initial) {
        this(owner, archive, source, singleFile, availableFolders, initial,
                job -> Thread.ofVirtual().name("archiver-import").start(job));
    }

    /**
     * Initializes the import dialog with the supplied owner.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param archive open document archive supplying the inventory and catalog
     * @param source filesystem path supplying the document to process
     * @param singleFile source exported by SingleFile
     * @param availableFolders archive folders eligible as import destinations
     * @param initial initial value used to populate the view
     * @param worker executor running the background task
     */
    ImportDialog(Window owner, LocalArchive archive, Path source, boolean singleFile,
                 List<Folder> availableFolders, Folder initial, Executor worker) {
        initOwner(owner);
        setTitle(singleFile ? "SingleFile ablegen" : "Datei ablegen");
        setHeaderText(source.getFileName().toString());

        var models = new ViewModelContext();
        try {
            var view = ViewLoader.loadWithDependencies(ImportForm.class.getResource("ImportForm.fxml"),
                    new ImportForm.Draft(archive, source, availableFolders, initial), ArchiveViews.dependencies(CONTROLLERS), models);
            draft = (ImportForm.DraftViewModel) view.getViewModel();
            var pane = getDialogPane();
            pane.setContent(view.getRoot());
            var file = new ButtonType("Ablegen", ButtonData.OK_DONE);
            pane.getButtonTypes().setAll(file, ButtonType.CANCEL);
            setResultConverter(button -> button == file);
            var submit = pane.lookupButton(file);
            var cancel = pane.lookupButton(ButtonType.CANCEL);
            var importFile = new AsyncCommand<Void>(draft.submitDisabledProperty().not().and(verified), worker,
                    () -> createImportTask(archive, source));
            ChangeListener<AsyncCommand.State<Void>> completion = (sourceState, previous, state) -> {
                if (state.phase() == AsyncCommand.Phase.SUCCEEDED) {
                    pending = null;
                    draft.finishImport();
                    setResult(true);
                    close();
                } else if (state.phase() == AsyncCommand.Phase.FAILED) {
                    var request = pending;
                    pending = null;
                    draft.failImport(request, state.error());
                }
            };
            importFile.stateProperty().addListener(completion);
            submit.disableProperty().bind(Bindings.not(importFile.getCommand().getCanExecute()));
            cancel.disableProperty().bind(draft.busyProperty());
            EventHandler<ActionEvent> submitHandler = event -> {
                event.consume();
                importFile.getCommand().execute();
            };
            submit.addEventFilter(ActionEvent.ACTION, submitHandler);
            setOnCloseRequest(event -> {
                if (draft.busyProperty().get()) {
                    event.consume();
                }
            });
            // The native close request can hide the Stage after a veto on the Dialog.
            EventHandler<WindowEvent> protectWorker = event -> {
                if (draft.busyProperty().get()) event.consume();
            };
            var dialogWindow = pane.getScene().getWindow();
            dialogWindow.addEventFilter(WindowEvent.WINDOW_CLOSE_REQUEST, protectWorker);
            setOnHidden(event -> {
                draft.stopValidation();
                dialogWindow.removeEventFilter(WindowEvent.WINDOW_CLOSE_REQUEST, protectWorker);
                importFile.stateProperty().removeListener(completion);
                importFile.close();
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

    /**
     * Registers the controllers needed to construct the FXML view.
     *
     * @return application context used to resolve the view and its dependencies
     */
    private static ApplicationContext controllers() {
        var context = ArchiveViews.controllers();
        context.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
        return context;
    }

    /**
     * Builds the background task that publishes the accepted import draft.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param source filesystem path supplying the document to process
     * @return the background task that publishes the accepted import draft
     */
    private Task<Void> createImportTask(LocalArchive archive, Path source) {
        var request = draft.beginImport();
        if (request == null) {
            throw new IllegalStateException("Das Ablageziel ist nicht mehr verfügbar.");
        }
        pending = request;
        return new Task<>() {
            @Override protected Void call() throws Exception {
                checkSession.run();
                archive.importFile(source, request.folder(), request.name(), request.tags());
                return null;
            }
        };
    }

    /**
     * Creates the destination chooser for archive folders.
     *
     * @param values values to compare, convert or persist
     * @param selected value or rows currently selected
     * @return values available for selection in the form
     */
    static ComboBox<Folder> folderPicker(List<Folder> values, Folder selected) {
        var choices = new ComboBox<Folder>();
        configureFolderPicker(choices, values);
        choices.setValue(selected);
        return choices;
    }

    /**
     * Connects destination choices to the import form.
     *
     * @param choices values available for selection in the form
     * @param values values to compare, convert or persist
     */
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

    /**
     * Splits the entered labels into tag values for import.
     *
     * @param text text to parse, index or display
     * @return ordered results
     */
    static List<String> splitTags(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(tag -> !tag.isEmpty()).toList();
    }

    /**
     * Formats an archive-relative directory for the destination chooser.
     *
     * @param path location of the file or archive entry
     * @return an archive-relative directory for the destination chooser
     */
    static String display(String path) {
        return path.isEmpty() ? "Archivwurzel" : path;
    }
}
