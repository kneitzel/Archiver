package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.core.FolderRules;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.Pending;
import de.neitzel.archiver.core.LocalArchive.Snapshot;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.fx.docking.Dockable;
import de.neitzel.fx.docking.DockableId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.CommandBindings;
import de.neitzel.fx.view.LoadedView;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import javafx.beans.Observable;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import lombok.Getter;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javafx.util.StringConverter;

/** Owns one archive window, its docking views, archive session and background file operations. */
public final class ArchiveBrowser extends Application implements ArchiveWindowModel {
    /** Formatter for date in the archive interface. */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    /** Control used to display or edit folders in archive browser. */
    private TreeView<Folder> folders;
    /** Observable archive visible used by archive browser. */
    private final SimpleBooleanProperty archiveVisible = new SimpleBooleanProperty();
    /** Observable folder selected used by archive browser. */
    private final SimpleBooleanProperty folderSelected = new SimpleBooleanProperty();
    /** Observable can close archive used by archive browser. */
    private final SimpleBooleanProperty canCloseArchive = new SimpleBooleanProperty(true);
    /** View-model context shared by components of the archive window. */
    private final ViewModelContext windowModels = new ViewModelContext();
    /** Loaded FXML instance owning the window controller and its models. */
    private LoadedView windowView;
    /** Observable selected entry used by archive browser. */
    private final javafx.beans.property.SimpleObjectProperty<Entry> selectedEntry =
            new javafx.beans.property.SimpleObjectProperty<>();
    /** Lookup of folder tabs maintained by archive browser. */
    private final Map<Dockable, FolderContents> folderTabs = new java.util.LinkedHashMap<>();
    /** Collection of document details maintained by archive browser. */
    private final Set<DocumentDetails> documentDetails = new HashSet<>();
    /** Lookup of picture tabs maintained by archive browser. */
    private final Map<Dockable, DocumentDetails> pictureTabs = new java.util.LinkedHashMap<>();
    /** Folder tab receiving window-level actions. */
    private FolderContents activeContents;
    /** Sequence for unique folder dockable identifiers within this window. */
    private long folderTabSequence;
    /** Sequence for unique document dockable identifiers within this window. */
    private long documentTabSequence;
    /** Visibility expression for folder entries. */
    private String hiddenFiles = UserSettings.DEFAULT_HIDDEN_FILES;
    /** Collection of hidden entries maintained by archive browser. */
    private Set<String> hiddenEntries = Set.of();
    /** Status text shared between the running archive operation and the window model. */
    private final StringProperty operationStatus = new SimpleStringProperty("Öffne einen Ordner als Archiv.");
    /** Blocks conflicting window commands while a background archive operation runs. */
    private final SimpleBooleanProperty operationBusy = new SimpleBooleanProperty();
    /** Observable browsing during scan used by archive browser. */
    private final SimpleBooleanProperty browsingDuringScan = new SimpleBooleanProperty();
    /** Observable initial scan used by archive browser. */
    private final SimpleBooleanProperty initialScan = new SimpleBooleanProperty();
    /** Lookup of folder listings maintained by archive browser. */
    private final Map<String, LocalArchive.FolderListing> folderListings = new HashMap<>();
    /** Collection of requested folders maintained by archive browser. */
    private final Set<String> requestedFolders = new HashSet<>();
    /** Collection of opening documents maintained by archive browser. */
    private final Set<String> openingDocuments = new HashSet<>();
    /** Coordinates background scanning with user-initiated folder reads. */
    private ScanPriority scanPriority = new ScanPriority();
    /** Count of pending foreground folder reads. */
    private int foregroundReads;
    /** Observable can write used by archive browser. */
    private final SimpleBooleanProperty canWrite = new SimpleBooleanProperty();
    /** Configuration values used for the operation. */
    private final UserSettings settings;
    /** Resolver for named layouts and folder-local presentation overrides. */
    private final FolderViewSettings folderViewSettings;
    /** Open JavaFX windows in the current session. */
    private final Set<ArchiveBrowser> windows;
    /** Docking workspace that owns the open views and their activation state. */
    private ArchiveWorkspace workspace;
    /** Dockable containing the archive's overview and navigation controls. */
    private Dockable overview;
    /** Dockable containing the archive trash inventory. */
    private Dockable trashTab;
    /** Bound controls for browsing and restoring deleted entries. */
    private TrashPane trashPane;
    /** Whether viewing trash applies to the current archive browser. */
    private boolean viewingTrash;
    /** Control used to display or edit trash button in archive browser. */
    private Button trashButton;
    /** Control used to display or edit stage in archive browser. */
    private Stage stage;
    /** Archive session or root being accessed. */
    private LocalArchive archive;
    /** Observable catalog snapshot used by archive browser. */
    private final ObjectProperty<Snapshot> catalogSnapshot = new SimpleObjectProperty<>();
    /** Coordinator for archive-local account registration and synchronization. */
    private MailAccounts mailAccounts;
    /** Whether catalog refresh failed applies to the current archive browser. */
    private boolean catalogRefreshFailed;

    /** Initializes the archive browser. */
    public ArchiveBrowser() {
        this(new java.util.LinkedHashSet<>(), MailLanguage.SETTINGS, new FolderViewSettings(MailLanguage.SETTINGS));
    }

    /**
     * Initializes the archive browser with the supplied windows.
     *
     * @param windows open JavaFX windows in the current session
     * @param settings configuration values used for the operation
     * @param folderViewSettings source of per-folder and named grid presentation settings
     */
    private ArchiveBrowser(Set<ArchiveBrowser> windows, UserSettings settings, FolderViewSettings folderViewSettings) {
        this.windows = windows;
        this.settings = settings;
        this.folderViewSettings = folderViewSettings;
    }

    /** {@inheritDoc} */
    @Override
    public void start(Stage window) {
        initializeWindow(window);
        startArguments();
    }

    /**
     * Builds the archive window and attaches its FXML controls and docking workspace.
     *
     * @param window window that owns the controls or operation
     */
    private void initializeWindow(Stage window) {
        stage = window;
        windows.add(this);
        stage.addEventFilter(WindowEvent.WINDOW_CLOSE_REQUEST, event -> {
            if (operationBusy.get() || foregroundReads > 0) event.consume();
        });
        stage.addEventHandler(WindowEvent.WINDOW_HIDDEN, event -> disposeWindow());
        stage.getIcons().add(new Image(ArchiveBrowser.class.getResource("/icon.png").toExternalForm()));
        try {
            var expression = settings.hiddenFiles();
            java.util.regex.Pattern.compile(expression);
            hiddenFiles = expression;
        } catch (IOException | IllegalArgumentException failure) {
            operationStatus.set("Versteckte Dateien konnten nicht geladen werden · " + failure.getMessage());
        }
        var context = new ApplicationContext(ArchiveWindowController.class);
        try {
            windowView = ViewLoader.loadWithDependencies(ArchiveBrowser.class.getResource("ArchiveWindow.fxml"), this,
                    ArchiveViews.dependencies(context), windowModels);
        } catch (RuntimeException failure) {
            windows.remove(this);
            windowModels.close();
            throw failure;
        }
        stage.setScene(new Scene(windowView.getRoot(), 1330, 690));
        stage.setTitle("Archiver");
        // Showing the stage attaches the split pane's content before docking is initialized.
        stage.show();
        initializeWorkspace();
    }

    /** {@inheritDoc} */
    @Override
    public void configureWindow(TreeView<Folder> folders, Button trashButton, de.neitzel.fx.docking.DockPane dockPane) {
        this.folders = folders;
        this.trashButton = trashButton;
        archiveVisible.bind(folders.rootProperty().isNotNull());
        folderSelected.bind(folders.getSelectionModel().selectedItemProperty().isNotNull());
        folders.setCellFactory(tree -> folderCell());
        folders.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && folders.getSelectionModel().getSelectedItem() != null) {
                openFolder(selectedFolder(), false);
                event.consume();
            }
        });
        workspace = new ArchiveWorkspace(dockPane, dockPane.getInitialLayout());
        ArchiveIcons.TRASH.install(trashButton, "Papierkorb öffnen");
    }

    /** {@inheritDoc} */
    @Override
    public void releaseWindowControls() {
        archiveVisible.unbind();
        folderSelected.unbind();
        folders.setCellFactory(null);
        folders.setOnKeyPressed(null);
    }

    /** Opens a slideshow for the image entries in the current folder. */
    private void startFolderSlideshow() {
        showSlideshow(activeContents == null ? selectedFolder().path() : activeContents.folderPath(), null);
    }

    /** Connects the docking workspace to the window-level commands. */
    private void initializeWorkspace() {
        workspace.attach(stage, this::floatingMenu);
        var contents = createContents();
        overview = new Dockable(new DockableId("archive-overview"), contents);
        folderTabs.put(overview, contents);
        workspace.onActivation(this::activateContents);
        overview.setTitle("Archiv");
        overview.setMainWindowOnly(true);
        workspace.showDocument(overview);
    }

    /** Processes the archive or import arguments supplied at launch. */
    private void startArguments() {
        var arguments = getParameters().getRaw();
        Path directory = null;
        Path html = null;
        boolean readOnly = false;
        try {
            for (int index = 0; index < arguments.size(); index++) {
                var argument = arguments.get(index);
                switch (argument) {
                    case "--read-only" -> readOnly = true;
                    case "--singlefile" -> html = Path.of(arguments.get(++index));
                    default -> {
                        if (directory != null || argument.startsWith("--")) {
                            throw new IllegalArgumentException();
                        }
                        directory = Path.of(argument);
                    }
                }
            }
            if (readOnly && html != null) {
                throw new IllegalArgumentException();
            }
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            error("Startargumente", "Verwendung: Archiver [--read-only] [--singlefile Datei.html] [Archivverzeichnis]");
            return;
        }
        if (directory != null) {
            openArchive(directory, readOnly, html);
        } else if (html != null) {
            chooseArchive(false, html);
        } else {
            restoreArchive(readOnly);
        }
    }

    /**
     * Reopens the saved archive location using its recorded access mode.
     *
     * @param readOnly whether archive writes are disallowed
     */
    private void restoreArchive(boolean readOnly) {
        try {
            var recent = settings.archives();
            if (!recent.isEmpty()) {
                var last = recent.getFirst();
                if (Files.isDirectory(last.path())) {
                    openArchive(last.path(), readOnly || last.readOnly(), null);
                } else {
                    operationStatus.set("Das zuletzt geöffnete Archiv ist derzeit nicht verfügbar.");
                }
            }
        } catch (IOException failure) {
            error("Archivhistorie konnte nicht geladen werden", failure.getMessage());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void populateRecent(Menu recent) {
        recent.getItems().clear();
        try {
            for (var location : settings.archives()) {
                var entry = new MenuItem(location.path() + (location.readOnly() ? " (schreibgeschützt)" : ""));
                entry.setDisable(!Files.isDirectory(location.path()));
                entry.setOnAction(event -> openArchive(location.path(), location.readOnly(), null));
                recent.getItems().add(entry);
            }
            if (recent.getItems().isEmpty()) {
                var empty = new MenuItem("Keine zuletzt geöffneten Archive");
                empty.setDisable(true);
                recent.getItems().add(empty);
            }
        } catch (IOException failure) {
            var unavailable = new MenuItem("Archivhistorie konnte nicht geladen werden");
            unavailable.setDisable(true);
            recent.getItems().add(unavailable);
        }
    }

    /** Displays the user's archive visibility and language settings. */
    private void editPreferences() {
        var dialog = new TextInputDialog(hiddenFiles);
        dialog.initOwner(stage);
        dialog.setTitle("Archiver-Einstellungen");
        dialog.setHeaderText("Versteckte Dateien");
        dialog.setContentText("RegEx für den vollständigen Dateinamen");
        var accept = dialog.getDialogPane().lookupButton(ButtonType.OK);
        accept.addEventFilter(ActionEvent.ACTION, event -> {
            try {
                java.util.regex.Pattern.compile(dialog.getEditor().getText());
            } catch (java.util.regex.PatternSyntaxException failure) {
                event.consume();
                error("Ungültiger regulärer Ausdruck", failure.getDescription());
            }
        });
        dialog.showAndWait().ifPresent(expression -> run("Einstellung wird gespeichert …", () -> {
            settings.rememberHiddenFiles(expression);
            return expression;
        }, saved -> {
            hiddenFiles = saved;
            refreshContents();
        }));
    }

    /**
     * Creates the command that activates the archive overview.
     *
     * @return the command that activates the archive overview
     */
    private MenuItem overviewItem() {
        return item("Archivübersicht anzeigen", this::showOverview);
    }

    /** Activates the overview in the current docking workspace. */
    private void showOverview() {
        if (!workspace.activate(overview.getId().value())) {
            workspace.showDocument(overview);
        }
    }

    /**
     * Builds the menu for a detached archive view.
     *
     * @param window window that owns the controls or operation
     * @return menu
     */
    private MenuBar floatingMenu(Window window) {
        var close = new MenuItem("Fenster schließen");
        close.setAccelerator(new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN));
        close.setOnAction(event -> window.fireEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSE_REQUEST)));
        var menu = new MenuBar(new Menu("Archiv", null, overviewItem(), closeArchiveItem(), close),
                new Menu("Bearbeiten", null, findItem(window)));
        menu.setUseSystemMenuBar(true);
        return menu;
    }

    /**
     * Locates the entry identified by its stored identifier.
     *
     * @param window window that owns the controls or operation
     * @return find
     */
    private MenuItem findItem(Window window) {
        var find = new MenuItem("Suchen …");
        find.setAccelerator(new KeyCodeCombination(KeyCode.F, KeyCombination.SHORTCUT_DOWN));
        var command = new Command(archiveVisible.and(initialScan.not()), () -> findIn(window));
        var registration = CommandBindings.bind(find, command);
        window.addEventHandler(WindowEvent.WINDOW_HIDDEN, event -> registration.close());
        return find;
    }

    /**
     * Looks for the requested menu item inside the supplied menu tree.
     *
     * @param window window that owns the controls or operation
     */
    private void findIn(Window window) {
        if (belongsTo(activeContents, window)) {
            activeContents.showFind();
            return;
        }
        var visible = folderTabs.entrySet().stream().filter(tab -> belongsTo(tab.getValue(), window)).findFirst();
        if (visible.isPresent()) {
            var tab = visible.get();
            workspace.activate(tab.getKey().getId().value());
            tab.getValue().showFind();
        } else if (window == stage) {
            showOverview();
            folderTabs.get(overview).showFind();
        }
    }

    /**
     * Checks whether a control belongs to the current archive window.
     *
     * @param contents entries or view associated with the current folder
     * @param window window that owns the controls or operation
     * @return true when a control belongs to the current archive window
     */
    private static boolean belongsTo(FolderContents contents, Window window) {
        return contents != null && contents.getScene() != null && contents.getScene().getWindow() == window;
    }

    /**
     * Shows the directory chooser for opening an archive in the requested mode.
     *
     * @param readOnly whether archive writes are disallowed
     */
    private void chooseArchive(boolean readOnly) {
        chooseArchive(readOnly, null);
    }

    /**
     * Shows the directory chooser for opening an archive in the requested mode.
     *
     * @param readOnly whether archive writes are disallowed
     * @param incoming new observation to compare with the stored value
     */
    private void chooseArchive(boolean readOnly, Path incoming) {
        var chooser = new DirectoryChooser();
        chooser.setTitle(readOnly ? "Archiv schreibgeschützt öffnen" : "Archiv öffnen");
        if (archive != null && Files.isDirectory(archive.getRoot())) {
            chooser.setInitialDirectory(archive.getRoot().toFile());
        }
        var directory = chooser.showDialog(stage);
        if (directory != null) {
            openArchive(directory.toPath(), readOnly, incoming);
        }
    }

    /**
     * Starts opening the selected archive location in an appropriate window.
     *
     * @param path location of the file or archive entry
     * @param readOnly whether archive writes are disallowed
     * @param incoming new observation to compare with the stored value
     */
    private void openArchive(Path path, boolean readOnly, Path incoming) {
        if (archive != null) {
            var additional = new ArchiveBrowser(windows, settings, folderViewSettings);
            additional.initializeWindow(new Stage());
            additional.loadArchive(path, readOnly, incoming, true);
        } else {
            loadArchive(path, readOnly, incoming, false);
        }
    }

    /**
     * Loads the archive model and presents its initial folder inventory.
     *
     * @param path location of the file or archive entry
     * @param readOnly whether archive writes are disallowed
     * @param incoming new observation to compare with the stored value
     * @param closeOnFailure whether to close the newly opened window when loading fails
     */
    private void loadArchive(Path path, boolean readOnly, Path incoming, boolean closeOnFailure) {
        record Opened(LocalArchive archive, LocalArchive.FolderListing root, IOException settingsFailure) {}
        String previousTitle = stage.getTitle();
        stage.setTitle(archiveTitle(path.toAbsolutePath().normalize(), readOnly));
        runWithProgress("Archivordner lesen …", progress -> {
            var opened = LocalArchive.openForBrowsing(path, readOnly);
            try {
                var root = opened.readFolder("");
                IOException settingsFailure = null;
                try {
                    settings.rememberArchive(opened.getRoot(), opened.isReadOnly());
                    folderViewSettings.initialize(opened);
                } catch (IOException failure) {
                    settingsFailure = failure;
                }
                return new Opened(opened, root, settingsFailure);
            } catch (Exception failure) {
                try {
                    opened.close();
                } catch (Exception closing) {
                    failure.addSuppressed(closing);
                }
                throw failure;
            }
        }, opened -> {
            archive = opened.archive();
            catalogSnapshot.set(null);
            mailAccounts = null;
            catalogRefreshFailed = false;
            canWrite.set(false);
            initialScan.set(true);
            folderListings.put("", opened.root());
            folders.setRoot(null);
            folderTabs.keySet().stream().filter(tab -> tab != overview).toList().forEach(workspace::close);
            showOverview();
            var initialContents = folderTabs.get(overview);
            initialContents.closeFind();
            initialContents.open(opened.root().folder());
            overview.setTitle("Archiv");
            if (opened.settingsFailure() != null) {
                error("Archiveinstellungen konnten nicht übernommen werden", opened.settingsFailure().getMessage());
            }
            Runnable finished = () -> {
                if (incoming != null) {
                    showImport(incoming, true);
                }
            };
            showFolderListings();
            scanArchive(false, finished);
        }, failure -> {
            stage.setTitle(previousTitle);
            reportFailure(failure);
            if (closeOnFailure && windows.size() > 1) workspace.quit();
        });
    }

    /**
     * Builds the menu item for closing the current archive session.
     *
     * @return cleanup callback for the associated view
     */
    private MenuItem closeArchiveItem() {
        var close = item("Archiv schließen", this::closeCurrentArchive);
        close.disableProperty().bind(operationBusy.or(folders.rootProperty().isNull()));
        return close;
    }

    /** Releases the active archive and updates the window lifecycle. */
    private void closeCurrentArchive() {
        if (archive == null || operationBusy.get() || foregroundReads > 0) return;
        if (windows.size() > 1) {
            workspace.quit();
            return;
        }
        operationBusy.set(true);
        workspace.closeSession().whenComplete((result, failure) -> {
            operationBusy.set(false);
            if (failure != null) {
                error("Archiv konnte nicht geschlossen werden", failure.getMessage());
            } else if (result instanceof de.neitzel.fx.docking.CloseResult.Closed) {
                releaseArchive();
                operationStatus.set("Öffne einen Ordner als Archiv.");
                stage.setTitle("Archiver");
                initializeWorkspace();
            }
        });
    }

    /**
     * Starts a background inventory refresh and publishes progress to the window.
     *
     * @param rebuild whether to reconstruct derived data even for unchanged files
     */
    private void scanArchive(boolean rebuild) {
        scanArchive(rebuild, () -> {});
    }

    /**
     * Starts a background inventory refresh and publishes progress to the window.
     *
     * @param rebuild whether to reconstruct derived data even for unchanged files
     * @param finished callback observing completion of the operation
     */
    private void scanArchive(boolean rebuild, Runnable finished) {
        browsingDuringScan.set(true);
        var priority = scanPriority;
        var source = archive;
        runWithProgress(rebuild ? "Volltextindex wird neu aufgebaut …" : "Archiv im Hintergrund einlesen …",
                progress -> source.refresh(rebuild, progress, priority::checkpoint), scanned -> {
                    browsingDuringScan.set(false);
                    catalogRefreshFailed = false;
                    initialScan.set(false);
                    folderListings.clear();
                    canWrite.set(!source.isReadOnly());
                    show(scanned);
                    finished.run();
                }, failure -> {
                    browsingDuringScan.set(false);
                    catalogRefreshFailed = true;
                    operationStatus.set("Aktualisierung fehlgeschlagen");
                    error("Archiv konnte nicht aktualisiert werden", failure.getMessage());
                });
    }

    /**
     * Asks the user to choose a file for the placement dialog.
     *
     * @param singleFile source exported by SingleFile
     */
    private void chooseImport(boolean singleFile) {
        var chooser = new FileChooser();
        chooser.setTitle(singleFile ? "SingleFile-Datei auswählen" : "Datei importieren");
        if (singleFile) {
            chooser.getExtensionFilters().setAll(new FileChooser.ExtensionFilter("HTML", "*.html", "*.htm"));
        }
        var file = chooser.showOpenDialog(stage);
        if (file != null) {
            showImport(file.toPath(), singleFile);
        }
    }

    /**
     * Opens the import form for the selected source file.
     *
     * @param file file accessed by the operation
     * @param singleFile source exported by SingleFile
     */
    private void showImport(Path file, boolean singleFile) {
        if (archive.isReadOnly()) {
            error("Schreibgeschütztes Archiv", "Dateien können hier nur gelesen werden.");
            return;
        }
        if (!Files.isRegularFile(file) || (singleFile && !file.getFileName().toString()
                .toLowerCase(Locale.ROOT).matches(".+\\.html?"))) {
            error("Import nicht möglich", singleFile ? "Bitte eine vorhandene HTML-Datei auswählen."
                    : "Bitte eine vorhandene Datei auswählen.");
            return;
        }
        var dialog = new ImportDialog(stage, archive, file, singleFile, orderedFolders(), selectedFolder());
        if (dialog.showAndWait().orElse(false)) {
            run("Archiv wird eingelesen …", archive::refresh, this::show);
        }
    }

    /** Starts a separate view for the current selection. */
    private void duplicateSelected() {
        showImport(archive.getRoot().resolve(selectedEntry.get().path()), false);
    }

    /**
     * Resolves the folder currently selected in the archive UI.
     *
     * @return the folder currently selected in the archive UI
     */
    private Folder selectedFolder() {
        var selected = folders.getSelectionModel().getSelectedItem();
        return selected == null ? snapshot().folders().getFirst() : selected.getValue();
    }

    /**
     * Orders available folders for display in a destination chooser.
     *
     * @return ordered results
     */
    private java.util.List<Folder> orderedFolders() {
        return snapshot().folders().stream()
                .sorted(Comparator.comparing(Folder::path, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** Shows the archive's filename-rule editor. */
    private void editNaming() {
        var folder = selectedFolder();
        run("Namensregeln werden gelesen …", () -> archive.namingRules(folder), existing -> {
            var dialog = new Dialog<ButtonType>();
            dialog.initOwner(stage);
            dialog.setTitle("Namensregeln bearbeiten");
            dialog.setHeaderText(folder.path().isEmpty() ? "Archivwurzel" : folder.path());
            var editor = new TextArea(existing);
            editor.setPrefColumnCount(60);
            editor.setPrefRowCount(12);
            editor.setPromptText("""
                    [{"pattern":"Rechnung-(?<jahr>[0-9]{4})",
                      "name":"Rechnung_${jahr}","folder":"${jahr}"}]
                    """);
            var message = new Label("Leer erbt die Regeln des Elternordners. null oder [] schaltet sie ab.");
            message.setWrapText(true);
            var pane = dialog.getDialogPane();
            pane.setContent(new VBox(8, editor, message));
            pane.getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
            pane.lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, event -> {
                try {
                    archive.saveNamingRules(folder, existing, editor.getText());
                } catch (Exception e) {
                    event.consume();
                    message.setText(e.getMessage());
                }
            });
            dialog.showAndWait();
        });
    }

    /** Shows the tag editor for the selected document. */
    private void editTags() {
        var entry = selectedEntry.get();
        var dialog = new TextInputDialog(String.join(", ", entry.tags()));
        dialog.initOwner(stage);
        dialog.setTitle("Tags bearbeiten");
        dialog.setHeaderText(entry.path());
        dialog.setContentText("Tags, durch Kommas getrennt");
        dialog.showAndWait().ifPresent(text -> updateEntries(() -> archive.setTags(entry, ImportDialog.splitTags(text))));
    }

    /** Opens the relocation workflow for the selected movable document. */
    private void move() {
        var entry = selectedEntry.get();
        if (entry == null || snapshot() == null || !snapshot().canMove(entry.path())) {
            error("Verschieben nicht möglich", "Diese E-Mail ist noch an den Serverabgleich gebunden.");
            return;
        }
        var origin = snapshot().folders().stream().filter(folder -> folder.path().equals(entry.folder()))
                .findFirst().orElseThrow();
        var folder = ImportDialog.folderPicker(orderedFolders(), origin);
        var name = new TextField(entry.name());
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(stage);
        dialog.setTitle("Verschieben oder umbenennen");
        dialog.setHeaderText(entry.path());
        dialog.getDialogPane().setContent(new VBox(8, new Label("Zielordner"), folder,
                new Label("Dateiname"), name));
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            String target = folder.getValue().path();
            var filename = name.getText();
            mutateFiles(() -> {
                archive.move(entry, target, filename);
                return archive.cachedSnapshot().orElseThrow(() -> new IOException("Archivkatalog fehlt."));
            });
        }
    }

    /** Prompts for assignment of unresolved document metadata. */
    private void assign() {
        if (snapshot().pending().isEmpty()) {
            var notice = new Alert(Alert.AlertType.INFORMATION, "Es gibt keine früheren Archiveinträge.", ButtonType.OK);
            notice.initOwner(stage);
            notice.showAndWait();
            return;
        }
        var previous = new ComboBox<Pending>();
        previous.getItems().setAll(snapshot().pending().stream()
                .sorted(Comparator.comparing(Pending::formerPath)).toList());
        previous.setConverter(new StringConverter<>() {
            @Override public String toString(Pending entry) {
                return entry == null ? "" : entry.formerPath() + " · "
                        + (entry.firstSeen() == null ? "" : DATE.format(entry.firstSeen()) + " · ")
                        + (entry.tags().isEmpty() ? "keine Tags" : String.join(", ", entry.tags()))
                        + (entry.position() == null ? "" : " · Leseposition");
            }
            @Override public Pending fromString(String text) {
                throw new UnsupportedOperationException();
            }
        });
        previous.getSelectionModel().selectFirst();
        var current = new ComboBox<Entry>();
        current.getItems().setAll(snapshot().entries().stream().sorted(Comparator.comparing(Entry::path)).toList());
        current.setConverter(new StringConverter<>() {
            @Override public String toString(Entry entry) {
                return entry == null ? "" : entry.path();
            }
            @Override public Entry fromString(String text) {
                throw new UnsupportedOperationException();
            }
        });
        current.setValue(selectedEntry.get());
        var tags = new CheckBox("Tags übernehmen");
        tags.setSelected(true);
        var position = new CheckBox("Leseposition übernehmen");
        position.setDisable(previous.getValue().position() == null);
        var hint = new Label("Bei geänderten Ausgaben wird die Lesestelle zur späteren Prüfung vorgemerkt.");
        hint.setWrapText(true);
        previous.valueProperty().addListener((property, before, after) -> {
            position.setSelected(false);
            position.setDisable(after == null || after.position() == null);
        });
        var assign = new ButtonType("Zuordnen", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        var discard = new ButtonType("Metadaten verwerfen", javafx.scene.control.ButtonBar.ButtonData.OTHER);
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(stage);
        dialog.setTitle("Frühere Archiveinträge zuordnen");
        var pane = dialog.getDialogPane();
        pane.setContent(new VBox(9, new Label("Früherer Eintrag"), previous, new Label("Aktueller Eintrag"),
                current, tags, position, hint));
        pane.getButtonTypes().setAll(assign, discard, ButtonType.CANCEL);
        pane.lookupButton(assign).disableProperty().bind(current.valueProperty().isNull());
        var action = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (action == assign) {
            var from = previous.getValue();
            var to = current.getValue();
            boolean takeTags = tags.isSelected();
            boolean takePosition = position.isSelected();
            updateEntries(() -> archive.assign(from, to, takeTags, takePosition));
        }
        if (action == discard) {
            var confirm = new Alert(Alert.AlertType.CONFIRMATION, "Gespeicherte Tags und Leseposition verwerfen?",
                    ButtonType.OK, ButtonType.CANCEL);
            confirm.initOwner(stage);
            if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                var from = previous.getValue();
                updateEntries(() -> archive.discard(from));
            }
        }
    }

    /** Archive edit that can fail before the updated snapshot is published. */
    @FunctionalInterface
    private interface EntryEdit {
        /**
         * Persists the accepted document edit.
         *
         * @throws Exception if the underlying operation cannot be completed
         */
        void save() throws Exception;
    }

    /**
     * Refreshes displayed document rows after an archive mutation.
     *
     * @param edit change to apply to the document or settings
     */
    private void updateEntries(EntryEdit edit) {
        run("Archiv wird aktualisiert …", () -> {
            edit.save();
            return archive.refresh();
        }, this::showEdited);
    }

    /**
     * Displays the document state resulting from an accepted edit.
     *
     * @param updated new state to publish
     */
    private void showEdited(Snapshot updated) {
        show(updated);
        // Reload after selection, tree and context-menu callbacks have finished.
        // Resolve the tabs at execution time so closed tabs are not reloaded.
        Platform.runLater(() -> folderTabs.values().forEach(FolderContents::reload));
    }

    /**
     * Publishes the new archive snapshot and restores the current navigation selection.
     *
     * @param updated new state to publish
     */
    private void show(Snapshot updated) {
        var selection = folders.getSelectionModel().getSelectedItem();
        String selected = selection == null || selection.getValue() == null ? "" : selection.getValue().path();
        var expanded = new java.util.HashSet<String>();
        rememberExpanded(folders.getRoot(), expanded);
        catalogSnapshot.set(updated);

        var items = new HashMap<String, TreeItem<Folder>>();
        for (var folder : updated.folders()) {
            var item = new TreeItem<>(folder);
            item.setExpanded(folder.parent() == null || expanded.contains(folder.path()));
            items.put(folder.path(), item);
            if (folder.parent() != null) {
                items.get(folder.parent()).getChildren().add(item);
            }
        }
        var byName = Comparator.comparing((TreeItem<Folder> item) -> item.getValue().name(),
                String.CASE_INSENSITIVE_ORDER);
        items.values().forEach(item -> {
            item.getChildren().sort(byName);
            if (initialScan.get() && !folderListings.containsKey(item.getValue().path())
                    && item.getChildren().isEmpty()) item.getChildren().add(new TreeItem<>());
        });
        var root = items.get("");
        root.addEventHandler(TreeItem.<Folder>branchExpandedEvent(), event -> {
            var expandedItem = event.getTreeItem();
            if (expandedItem.getValue() != null) requestFolder(expandedItem.getValue());
        });
        folders.setRoot(root);
        folders.getSelectionModel().select(items.getOrDefault(selected, items.get("")));
        stage.setTitle(archiveTitle(archive.getRoot(), archive.isReadOnly()));
        refreshContents();
        folderTabs.forEach((tab, contents) -> updated.folders().stream()
                .filter(folder -> folder.path().equals(contents.folderPath())).findFirst()
                .ifPresent(folder -> tab.setTitle(folder.name())));
    }

    /**
     * Formats the archive name for the window title.
     *
     * @param path location of the file or archive entry
     * @param readOnly whether archive writes are disallowed
     * @return the archive name for the window title
     */
    private static String archiveTitle(Path path, boolean readOnly) {
        String location = path.toString();
        if (path.getParent() != null) {
            String parent = path.getParent().toString();
            String separator = path.getFileSystem().getSeparator();
            location = path.getFileName() + " (" + parent + (parent.endsWith(separator) ? "" : separator) + ")";
        }
        return "Archiver – " + location + (readOnly ? " · Schreibgeschützt" : "");
    }

    /**
     * Captures the folders expanded in the navigation tree.
     *
     * @param item entry targeted by the operation
     * @param paths paths involved in the operation
     */
    private static void rememberExpanded(TreeItem<Folder> item, Set<String> paths) {
        if (item != null && item.getValue() != null) {
            if (item.isExpanded()) {
                paths.add(item.getValue().path());
            }
            for (var child : item.getChildren()) {
                rememberExpanded(child, paths);
            }
        }
    }

    /** Refreshes open folder views against the latest archive state. */
    private void refreshContents() {
        if (snapshot() == null) return;
        hiddenEntries = HiddenFiles.entries(snapshot(), hiddenFiles);
        folderTabs.values().forEach(contents -> {
            contents.setPartial(initialScan.get());
            contents.update(archive, snapshot(), hiddenEntries);
        });
        trashButton.setText(snapshot().trashItems().isEmpty() ? "" : Integer.toString(snapshot().trashItems().size()));
        if (trashPane != null) trashPane.update(snapshot(), !archive.isReadOnly());
        refreshDocumentDetails();
    }

    /** Opens or activates the docked archive trash view. */
    private void showTrash() {
        if (operationBusy.get() || snapshot() == null) return;
        if (trashTab == null) {
            trashPane = new TrashPane(operationBusy, new TrashPane.Actions() {
                public void open(Entry entry) { showFile(entry, null); }
                public void restore(List<LocalArchive.TrashItem> items) { restoreNext(new java.util.ArrayDeque<>(items)); }
                public void delete(List<LocalArchive.TrashItem> items) { purgeTrash(items); }
                public void empty() { emptyTrash(); }
            });
            trashTab = new Dockable(new DockableId("archive-trash"), trashPane);
            trashTab.setTitle("Papierkorb");
            var pane = trashPane;
            trashTab.setOnClosed(() -> {
                pane.close();
                trashTab = null;
                trashPane = null;
            });
        }
        trashPane.update(snapshot(), !archive.isReadOnly());
        if (!workspace.activate(trashTab.getId().value())) workspace.showDocument(trashTab);
    }

    /**
     * Advances through the selected items to restore them from trash.
     *
     * @param remaining remaining byte or item allowance
     */
    private void restoreNext(java.util.ArrayDeque<LocalArchive.TrashItem> remaining) {
        if (operationBusy.get() || archive == null || archive.isReadOnly() || remaining.isEmpty()) return;
        var item = remaining.removeFirst();
        Path original = Path.of(item.originalPath());
        String parent = original.getParent() == null ? "" : original.getParent().toString().replace('\\', '/');
        var choices = orderedFolders();
        var origin = choices.stream().filter(folder -> folder.path().equals(parent)).findFirst().orElse(choices.getFirst());
        var folder = ImportDialog.folderPicker(choices, origin);
        var name = new TextField(original.getFileName().toString());
        Runnable suggest = () -> {
            try { name.setText(archive.availableRestoreName(item, folder.getValue().path())); }
            catch (IOException failure) { name.setText(original.getFileName().toString()); }
        };
        suggest.run();
        folder.valueProperty().addListener((property, old, selected) -> suggest.run());
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(stage);
        dialog.setTitle("Wiederherstellen");
        dialog.setHeaderText(item.originalPath());
        dialog.getDialogPane().setContent(new VBox(8, new Label("Zielordner"), folder, new Label("Name"), name));
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            String destination = folder.getValue().path(), filename = name.getText();
            run("Eintrag wird wiederhergestellt …", () -> archive.restoreTrash(item.id(), destination, filename), updated -> {
                mailAccounts = null;
                showEdited(updated);
                restoreNext(remaining);
            });
        }
    }

    /** Permanently purges all retained trash entries. */
    private void emptyTrash() {
        if (operationBusy.get() || archive == null || archive.isReadOnly() || snapshot().trashItems().isEmpty()) return;
        var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Alle Einträge im Papierkorb werden endgültig gelöscht. Dieser Vorgang kann nicht rückgängig gemacht werden.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(stage);
        confirm.setHeaderText("Papierkorb mit " + snapshot().trashItems().size() + " Einträgen leeren?");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) mutateFiles(archive::emptyTrash);
    }

    /**
     * Permanently removes the selected trash items and their derived data.
     *
     * @param items selected or retained items to process
     */
    private void purgeTrash(List<LocalArchive.TrashItem> items) {
        if (operationBusy.get() || archive == null || archive.isReadOnly() || items.isEmpty()) return;
        var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                String.join("\n", items.stream().map(LocalArchive.TrashItem::originalPath).toList())
                        + "\n\nDiese Einträge werden endgültig gelöscht, Ordner samt Inhalt. Dieser Vorgang kann nicht rückgängig gemacht werden.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(stage);
        confirm.setHeaderText(items.size() + " ausgewählte Papierkorbeinträge endgültig löschen?");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
            mutateFiles(() -> archive.purgeTrash(items.stream().map(LocalArchive.TrashItem::id).toList()));
    }

    /** Reflects the latest operation or selection in the status display. */
    private void updateStatus() {
        if (snapshot() == null || operationBusy.get()) return;
        if (viewingTrash) {
            operationStatus.set("Papierkorb · " + snapshot().trashItems().size() + " Einträge · " + snapshot().deletedEntries().size() + " Dateien"
                    + (archive.isReadOnly() ? " · Schreibgeschützt" : ""));
            return;
        }
        if (activeContents == null) return;
        if (!activeContents.searchError().isEmpty()) {
            operationStatus.set(activeContents.searchError());
            return;
        }
        operationStatus.set(activeContents.resultSummary()
                + (archive.isReadOnly() ? " · Schreibgeschützt" : "")
                + (catalogRefreshFailed ? " · Aktualisierung fehlgeschlagen" : "")
                + (snapshot().newViolations() == 0 ? ""
                : " · Neu erkannte unzulässige Formate: " + snapshot().newViolations()));
    }

    /**
     * Creates the folder contents component for a docking tab.
     *
     * @return the folder contents component for a docking tab
     */
    private FolderContents createContents() {
        var contents = new FolderContents(entry -> showFile(entry, null),
                this::openFolderIn, this::showPlace, this::updateStatus, new FolderContents.RowActions() {
            @Override public void open(FolderContents owner, FolderContents.Row row, boolean newTab) {
                if (operationBusy.get() && !browsingDuringScan.get()) return;
                if (row.directory() != null) {
                    if (newTab) openFolder(row.directory(), true);
                    else openFolderIn(owner, row.directory());
                } else showFile(row.entry(), null, newTab);
            }
            @Override public void external(FolderContents.Row row) {
                if (operationBusy.get() && !browsingDuringScan.get()) return;
                if (row.directory() == null) openFile(row.entry());
                else prioritize(() -> {
                    var path = archive.getRoot().resolve(row.archivePath()).toRealPath();
                    if (!path.startsWith(archive.getRoot())) throw new IOException("Ordner liegt außerhalb des Archivs.");
                    DocumentViews.openExternally(path);
                    return null;
                }, unused -> {}, ArchiveBrowser.this::reportFailure);
            }
            @Override public void move(List<FolderContents.Row> rows) { moveRows(rows); }
            @Override public void delete(List<FolderContents.Row> rows) { deleteRows(rows); }
            @Override public boolean busy() { return operationBusy.get() && !browsingDuringScan.get(); }
            @Override public boolean editsBlocked() { return operationBusy.get() || initialScan.get(); }
            @Override public List<Observable> availabilityDependencies() {
                return List.of(operationBusy, browsingDuringScan, initialScan);
            }
            @Override public void slideshow(FolderContents.Row row) {
                if (row.directory() != null) showSlideshow(row.directory().path(), null);
                else showSlideshow(row.entry().folder(), row.entry().path());
            }
        });
        contents.configureViews(folderViewSettings, this::reportFailure);
        return contents;
    }

    /**
     * Applies the requested relocation to the selected folder rows.
     *
     * @param rows rows in the order supplied by the caller
     */
    private void moveRows(List<FolderContents.Row> rows) {
        if (operationBusy.get() || archive == null || archive.isReadOnly()) return;
        var selected = rows.stream().map(FolderContents.Row::archivePath).toList();
        var choices = orderedFolders().stream().filter(folder -> selected.stream()
                .noneMatch(path -> folder.path().equals(path) || folder.path().startsWith(path + "/"))).toList();
        if (choices.isEmpty()) return;
        var target = ImportDialog.folderPicker(choices, choices.getFirst());
        var dialog = new Dialog<ButtonType>();
        dialog.initOwner(stage);
        dialog.setTitle("Verschieben");
        dialog.setHeaderText(rows.size() + " ausgewählte Einträge verschieben");
        dialog.getDialogPane().setContent(new VBox(8, new Label("Zielordner im Archiv"), target));
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            String folder = target.getValue().path();
            mutateFiles(() -> archive.movePaths(selected, folder),
                    () -> folderTabs.values().forEach(contents -> contents.relocated(selected, folder)));
        }
    }

    /**
     * Submits the selected folder rows for recoverable deletion.
     *
     * @param rows rows in the order supplied by the caller
     */
    private void deleteRows(List<FolderContents.Row> rows) {
        if (operationBusy.get() || archive == null || archive.isReadOnly()) return;
        if (snapshot() == null || rows.stream().anyMatch(row -> LocalArchive.isDeleted(row.entry()) || !snapshot().canMove(row.archivePath()))) return;
        var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Die ausgewählten Dateien und Ordner samt Inhalt werden in den lokalen Papierkorb verschoben.\n"
                        + "Sie können dort wiederhergestellt oder endgültig entfernt werden.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(stage);
        confirm.setHeaderText(rows.size() + " ausgewählte Einträge löschen?");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
            mutateFiles(() -> archive.deletePaths(rows.stream().map(FolderContents.Row::archivePath).toList()));
    }

    /**
     * Runs a file mutation and reconciles the visible archive state afterward.
     *
     * @param operation operation to run or journal entry to recover
     */
    private void mutateFiles(Callable<Snapshot> operation) {
        mutateFiles(operation, () -> {});
    }

    /**
     * Runs a file mutation and reconciles the visible archive state afterward.
     *
     * @param operation operation to run or journal entry to recover
     * @param relocated resulting path or item after a move
     */
    private void mutateFiles(Callable<Snapshot> operation, Runnable relocated) {
        run("Archiv und Volltextindex werden aktualisiert …", operation, updated -> {
            mailAccounts = null;
            relocated.run();
            folderTabs.values().forEach(FolderContents::clearSelection);
            showEdited(updated);
        });
    }

    /**
     * Makes the selected folder tab the target for window-level commands.
     *
     * @param tab target tab in the docking workspace
     */
    private void activateContents(Dockable tab) {
        selectedEntry.unbind();
        viewingTrash = tab != null && tab == trashTab;
        activeContents = tab == null ? null : folderTabs.get(tab);
        if (activeContents == null) {
            selectedEntry.set(null);
        } else {
            var selection = activeContents.selection();
            selectedEntry.bind(javafx.beans.binding.Bindings.createObjectBinding(() -> {
                var row = selection.get();
                return row == null ? null : row.entry();
            }, selection));
        }
        updateStatus();
    }

    /**
     * Creates a tree cell for the archive's folder navigator.
     *
     * @return tree cell with navigation and archive actions for its folder
     */
    private TreeCell<Folder> folderCell() {
        return new TreeCell<>() {
            private final MenuItem open = folderItem("Öffnen", false);
            private final MenuItem tab = folderItem("In neuem Tab öffnen", true);
            private final MenuItem config = item("Ordnerkonfiguration …", () -> editRules(getItem()));
            private final MenuItem slideshow = slideshowItem();
            private final javafx.scene.control.ContextMenu actions = new javafx.scene.control.ContextMenu(open, tab, config, slideshow);

            {
                setOnMouseClicked(event -> {
                    if (!isEmpty() && event.getButton() == javafx.scene.input.MouseButton.PRIMARY
                            && event.getClickCount() == 2) {
                        openFolder(getItem(), false);
                    }
                });
            }

            private MenuItem slideshowItem() {
                var action = new MenuItem("Diashow starten");
                action.disableProperty().bind(operationBusy.and(browsingDuringScan.not()));
                action.setOnAction(event -> showSlideshow(getItem().path(), null));
                return action;
            }

            private MenuItem folderItem(String label, boolean newTab) {
                var action = new MenuItem(label);
                action.disableProperty().bind(operationBusy.and(browsingDuringScan.not()));
                action.setOnAction(event -> openFolder(getItem(), newTab));
                return action;
            }

            @Override protected void updateItem(Folder folder, boolean empty) {
                super.updateItem(folder, empty);
                setText(empty || folder == null ? null : folder.name());
                setContextMenu(empty || folder == null ? null : actions);
            }
        };
    }

    /**
     * Opens the requested folder in the current window or in a new tab.
     *
     * @param folder archive folder record selected for browsing
     * @param newTab whether to create a separate tab for this view
     */
    private void openFolder(Folder folder, boolean newTab) {
        if (folder == null || snapshot() == null || operationBusy.get() && !browsingDuringScan.get()) return;
        requestFolder(folder);
        if (newTab) {
            var contents = createContents();
            var tab = new Dockable(new DockableId("folder-" + ++folderTabSequence), contents);
            tab.setTitle(folder.name());
            tab.setOnClosed(() -> {
                folderTabs.remove(tab);
                contents.close();
            });
            folderTabs.put(tab, contents);
            contents.open(folder);
            contents.setPartial(initialScan.get());
            contents.update(archive, snapshot(), hiddenEntries);
            workspace.showDocument(tab);
        } else {
            if (activeContents == null) showOverview();
            var target = activeContents == null ? folderTabs.get(overview) : activeContents;
            openFolderIn(target, folder);
        }
    }

    /**
     * Displays the requested folder in the specified folder view.
     *
     * @param target folder view chosen for the navigation request
     * @param folder archive folder record selected for browsing
     */
    private void openFolderIn(FolderContents target, Folder folder) {
        if (operationBusy.get() && !browsingDuringScan.get()) return;
        requestFolder(folder);
        target.open(folder);
        folderTabs.forEach((tab, contents) -> {
            if (contents == target) tab.setTitle(folder.name());
        });
        var item = folders.getRoot();
        if (item == null) return;
        for (var name : folder.path().isEmpty() ? List.<String>of() : List.of(folder.path().split("/"))) {
            var child = item.getChildren().stream().filter(node -> node.getValue() != null && node.getValue().name().equals(name)).findFirst();
            if (child.isEmpty()) return;
            item.setExpanded(true);
            item = child.get();
        }
        folders.getSelectionModel().select(item);
    }

    /**
     * Prioritizes the selected folder read and updates its displayed children.
     *
     * @param folder archive folder record selected for browsing
     */
    private void requestFolder(Folder folder) {
        String path = folder.path();
        if (!initialScan.get() || folderListings.containsKey(path) || !requestedFolders.add(path)) return;
        var source = archive;
        prioritize(() -> source.readFolder(path), listing -> {
            requestedFolders.remove(path);
            if (initialScan.get()) {
                folderListings.put(path, listing);
                showFolderListings();
            }
        }, failure -> {
            requestedFolders.remove(path);
            if (initialScan.get()) reportFailure(failure);
        });
    }

    /** Publishes the available folder listings to the open views. */
    private void showFolderListings() {
        var knownFolders = new java.util.TreeMap<String, Folder>();
        var entries = new ArrayList<Entry>();
        for (var listing : folderListings.values()) {
            knownFolders.put(listing.folder().path(), listing.folder());
            listing.directories().forEach(folder -> knownFolders.putIfAbsent(folder.path(), folder));
            entries.addAll(listing.files());
        }
        show(new Snapshot(List.copyOf(knownFolders.values()), List.copyOf(entries), 0, List.of()));
    }

    /** Opens the management view for the selected mail account. */
    private void manageMail() {
        run("Mailkonten werden geladen …", () -> mailAccounts == null ? new MailAccounts(archive) : mailAccounts,
                accounts -> {
                    mailAccounts = accounts;
                    var dialog = new MailDialog(stage, accounts);
                    dialog.show();
                    if (dialog.changed()) {
                        run("Archiv wird eingelesen …", archive::refresh, this::show);
                    }
                });
    }

    /** Opens the document at the location identified by a search match. */
    private void showPlace() {
        var entry = selectedEntry.get();
        if (entry == null) {
            return;
        }
        var result = activeContents.result(entry);
        if (result == null || result.places().isEmpty()) {
            showFile(entry, null);
        } else if (result.places().size() == 1) {
            showFile(entry, result.places().getFirst());
        } else {
            var choices = new ChoiceDialog<SearchResult.Place>(result.places().getFirst(), result.places());
            choices.initOwner(stage);
            choices.setTitle("Zur Fundstelle");
            choices.setHeaderText(entry.name());
            choices.setContentText("Fundstelle");
            choices.getDialogPane().setMinWidth(600);
            choices.showAndWait().ifPresent(place -> showFile(entry, place));
        }
    }

    /**
     * Chooses an internal reader or an external application for the selected file.
     *
     * @param entry archive entry to inspect or modify
     * @param place reader location associated with the match
     */
    private void showFile(Entry entry, SearchResult.Place place) {
        showFile(entry, place, false);
    }

    /**
     * Chooses an internal reader or an external application for the selected file.
     *
     * @param entry archive entry to inspect or modify
     * @param place reader location associated with the match
     * @param newTab whether to create a separate tab for this view
     */
    private void showFile(Entry entry, SearchResult.Place place, boolean newTab) {
        if (entry == null || operationBusy.get() && !browsingDuringScan.get()) {
            return;
        }
        if (!DocumentViews.supported(entry.extension())) {
            openFile(entry);
            return;
        }
        if (ArchiveImages.supports(entry.extension())) {
            showPicture(entry, newTab);
            return;
        }
        LocalArchive source = archive;
        String key = "document:" + source.getRoot() + ":" + entry.id();
        if (!newTab && place == null && workspace.activate(key)) return;
        String tabKey = newTab || place != null ? key + ":" + ++documentTabSequence : key;
        if (!openingDocuments.add(tabKey)) return;
        prioritize(() -> DocumentViews.prepare(source, entry, place), prepared -> {
            openingDocuments.remove(tabKey);
            var details = details(source, entry);
            var view = prepared.view(details);
            var tab = new Dockable(new DockableId(tabKey), view.content());
            tab.setTitle(prepared.title());
            tab.setOnClosed(() -> { documentDetails.remove(details); view.close().run(); });
            workspace.showDocument(tab);
        }, failure -> {
            openingDocuments.remove(tabKey);
            reportFailure(failure);
        });
    }

    /**
     * Opens the selected archive image in a picture view.
     *
     * @param entry archive entry to inspect or modify
     * @param newTab whether to create a separate tab for this view
     */
    private void showPicture(Entry entry, boolean newTab) {
        if (!newTab) {
            for (var tab : pictureTabs.entrySet()) {
                var shown = tab.getValue().entry();
                if (shown.path().equals(entry.path())
                        && (shown.id().equals(entry.id()) || shown.provisional() || entry.provisional())
                        && workspace.activate(tab.getKey().getId().value())) return;
            }
        }
        String tabKey = "picture:" + ++documentTabSequence;
        String requestKey = newTab ? tabKey : "opening-picture:" + entry.path();
        if (!openingDocuments.add(requestKey)) return;
        var source = archive;
        var catalog = snapshot();
        String hiddenExpression = hiddenFiles;
        record Picture(ArchiveImages.Gallery gallery, javafx.scene.image.Image image) {}
        prioritize(() -> {
            var image = ArchiveImages.load(source.documentPath(entry));
            var gallery = LocalArchive.isDeleted(entry) ? new ArchiveImages.Gallery(entry.name(), List.of(entry))
                    : ArchiveImages.gallery(source, entry.folder(), catalog, hiddenExpression).including(entry);
            return new Picture(gallery, image);
        }, result -> {
            openingDocuments.remove(requestKey);
            var details = details(source, entry);
            var title = new javafx.beans.property.SimpleStringProperty(entry.name());
            var pane = new PicturePane(details, result.gallery(), result.image(), next -> {
                details.showEntry(next);
                refreshDocumentDetails();
                title.set(next.name());
            });
            var tab = new Dockable(new DockableId(tabKey), pane);
            tab.titleProperty().bind(title);
            tab.setFocusTarget(() -> pane);
            pictureTabs.put(tab, details);
            tab.setOnClosed(() -> {
                pictureTabs.remove(tab);
                documentDetails.remove(details);
                pane.close();
            });
            workspace.showDocument(tab);
        }, failure -> {
            openingDocuments.remove(requestKey);
            reportFailure(failure);
        });
    }

    /**
     * Presents the archive gallery in slideshow mode.
     *
     * @param folder folder within the current archive or mailbox scope
     * @param startPath initial archive or document location to open
     */
    private void showSlideshow(String folder, String startPath) {
        if (archive == null || snapshot() == null || operationBusy.get() && !browsingDuringScan.get()) return;
        var source = archive;
        var catalog = snapshot();
        String hiddenExpression = hiddenFiles;
        prioritize(() -> ArchiveImages.gallery(source, folder, catalog, hiddenExpression), slides -> {
            if (slides.pictures().isEmpty()) {
                var notice = new Alert(Alert.AlertType.INFORMATION, "Dieser Ordner enthält keine anzeigbaren Bilder.");
                notice.initOwner(stage);
                notice.setHeaderText(slides.name());
                notice.show();
                return;
            }
            var pane = new SlideshowPane(source, slides.pictures(), slides.position(startPath));
            var tab = new Dockable(new DockableId("slideshow:" + ++documentTabSequence), pane);
            tab.setTitle("Diashow · " + slides.name());
            tab.setOnClosed(pane::close);
            workspace.showDocument(tab);
        }, this::reportFailure);
    }

    /**
     * Builds the bound details component for a document entry.
     *
     * @param source active archive whose inventory is being displayed
     * @param entry archive entry to inspect or modify
     * @return view presenting document metadata and tags
     */
    private DocumentDetails details(LocalArchive source, Entry entry) {
        var details = new DocumentDetails(source, entry, operationBusy, this::changeTag);
        documentDetails.add(details);
        refreshDocumentDetails();
        return details;
    }

    /** Refreshes metadata and tag controls for the active document. */
    private void refreshDocumentDetails() {
        if (documentDetails.isEmpty() || snapshot() == null) return;
        var known = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var entries = new HashMap<String, Entry>();
        java.util.stream.Stream.concat(snapshot().entries().stream(), snapshot().deletedEntries().stream()).forEach(entry -> {
            known.addAll(entry.tags());
            entries.put(entry.id(), entry);
        });
        for (var details : documentDetails) {
            var current = details.archive() == archive ? entries.get(details.entry().id()) : null;
            details.update(current, known, !initialScan.get() && !archive.isReadOnly()
                    && !LocalArchive.isDeleted(current), operationBusy);
        }
    }

    /**
     * Applies an add or remove operation to the selected document's tags.
     *
     * @param editor control or model used to edit the selected item
     * @param tag label to assign, find or remove
     * @param add whether to add the tag instead of removing it
     */
    private void changeTag(DocumentDetails editor, String tag, boolean add) {
        var source = editor.archive();
        String id = editor.entry().id();
        if (operationBusy.get() || source != archive || archive.isReadOnly()) return;
        snapshot().entries().stream().filter(entry -> entry.id().equals(id)).findFirst().ifPresent(entry ->
                run("Tags werden gespeichert …", () -> source.changeTag(entry, tag, add), updated -> {
                    var entries = snapshot().entries().stream().map(current -> current.id().equals(id)
                            ? current.withTags(updated) : current).toList();
                    catalogSnapshot.set(new Snapshot(snapshot().folders(), entries, snapshot().newViolations(), snapshot().pending(),
                            snapshot().serverBoundPaths(), snapshot().deletedEntries(), snapshot().trashItems(), snapshot().mailAccountRoots()));
                    refreshContents();
                    if (add && documentDetails.contains(editor) && editor.entry().id().equals(id)) editor.clearInput();
                }));
    }

    /** {@inheritDoc} */
    @Override public void stop() {
        List.copyOf(windows).forEach(ArchiveBrowser::disposeWindow);
    }

    /** Releases resources owned by the closing window. */
    private void disposeWindow() {
        if (!windows.remove(this)) return;
        workspace.closeSession();
        try {
            releaseArchive();
        } finally {
            windowModels.close();
            windowView = null;
        }
    }

    /** Disconnects the current session, selection and per-archive background work. */
    private void releaseArchive() {
        activateContents(null);
        var primary = folderTabs.get(overview);
        if (primary != null) primary.close();
        folderTabs.clear();
        scanPriority.close();
        scanPriority = new ScanPriority();
        folderListings.clear();
        requestedFolders.clear();
        openingDocuments.clear();
        initialScan.set(false);
        browsingDuringScan.set(false);
        var previous = archive;
        archive = null;
        catalogSnapshot.set(null);
        mailAccounts = null;
        hiddenEntries = Set.of();
        canWrite.set(false);
        folders.setRoot(null);
        trashButton.setText("");
        if (previous != null) closeArchive(previous);
    }

    /**
     * Finishes the current archive session and detaches its views.
     *
     * @param archive open document archive supplying the inventory and catalog
     */
    private static void closeArchive(LocalArchive archive) {
        Thread.ofVirtual().name("archiver-close-index").start(() -> {
            try {
                archive.close();
            } catch (java.sql.SQLException ignored) {
                // The session has already been closed by the user.
            }
        });
    }

    /** Displays the selected folder's local placement and visibility policy. */
    private void editRules() {
        editRules(selectedFolder());
    }

    /**
     * Displays the selected folder's local placement and visibility policy.
     *
     * @param folder archive folder record selected for browsing
     */
    private void editRules(Folder folder) {
        var dialog = new Dialog<FolderRules>();
        dialog.initOwner(stage);
        dialog.setTitle("Ordnerregeln");
        dialog.setHeaderText(folder.path().isEmpty() ? archive.getRoot().toString() : folder.path());
        var rules = folder.rules();
        var mail = new CheckBox("Mail-Teilbaum beginnt in diesem Ordner");
        mail.setSelected(rules.mail());
        var description = new TextField(rules.description());
        var base = new ChoiceBox<FolderRules.Base>();
        base.getItems().setAll(FolderRules.Base.values());
        base.setConverter(new StringConverter<>() {
            @Override public String toString(FolderRules.Base value) {
                if (value == null) {
                    return "";
                }
                return switch (value) {
                    case INHERIT -> "Erben";
                    case ALL -> "Alle erlauben";
                    case NONE -> "Keine erlauben";
                };
            }

            @Override public FolderRules.Base fromString(String value) {
                throw new UnsupportedOperationException();
            }
        });
        base.setValue(rules.base());
        var add = new TextField(String.join(", ", new TreeSet<>(rules.add())));
        var remove = new TextField(String.join(", ", new TreeSet<>(rules.remove())));
        add.setPromptText("pdf, epub");
        remove.setPromptText("html, md");
        var form = new GridPane();
        form.setHgap(10);
        form.setVgap(10);
        form.addRow(0, new Label("Beschreibung"), description);
        form.addRow(1, new Label("Ausgangsliste"), base);
        form.addRow(2, new Label("Formate hinzufügen"), add);
        form.addRow(3, new Label("Formate entfernen"), remove);
        var hidden = new TextField(rules.hiddenFiles());
        hidden.setPromptText("z. B. \\.DS_Store|desktop\\.ini");
        form.addRow(4, new Label("Versteckte Dateien (RegEx)"), hidden);
        form.add(new Label("Gilt zusätzlich zu den Regeln der Anwendung und der Elternordner."), 1, 5);
        form.add(mail, 1, 6);
        form.setDisable(archive.isReadOnly());
        var pane = dialog.getDialogPane();
        pane.setContent(form);
        if (archive.isReadOnly()) {
            pane.getButtonTypes().setAll(ButtonType.CLOSE);
            dialog.showAndWait();
            return;
        }

        pane.getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        Supplier<FolderRules> edited = () -> new FolderRules(mail.isSelected(), description.getText(),
                base.getValue(), formats(add.getText()), formats(remove.getText()), hidden.getText());
        var result = new javafx.beans.property.SimpleObjectProperty<FolderRules>();
        pane.lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, event -> {
            try {
                result.set(edited.get());
            } catch (IllegalArgumentException e) {
                event.consume();
                error("Ungültige Ordnerregeln", e.getMessage());
            }
        });
        dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
        dialog.showAndWait().filter(value -> !value.equals(rules)).ifPresent(value -> preview(folder, value));
    }

    /**
     * Computes the affected inventory before a folder rule edit is committed.
     *
     * @param folder archive folder record selected for browsing
     * @param rules configured placement or matching rules
     */
    private void preview(Folder folder, FolderRules rules) {
        run("Auswirkungen der Regel werden geprüft …", () -> archive.previewRules(folder, rules), impact -> {
            var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                    "Neu betroffen: " + impact.files() + " Dateien in " + impact.folders()
                            + " Ordnern. Die Dateien bleiben erhalten.", ButtonType.OK, ButtonType.CANCEL);
            confirm.initOwner(stage);
            confirm.setHeaderText("Ordnerregel speichern?");
            if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
                return;
            }
            run("Ordnerregel wird gespeichert …", () -> {
                archive.saveRules(folder, rules);
                return archive.refresh();
            }, this::show);
        });
    }

    /** Opens the selected archive file using its format-specific viewer. */
    private void openFile() {
        openFile(selectedEntry.get());
    }

    /**
     * Opens the selected archive file using its format-specific viewer.
     *
     * @param selected value or rows currently selected
     */
    private void openFile(Entry selected) {
        if (selected == null) {
            return;
        }
        var source = archive;
        prioritize(() -> {
            var path = source.documentPath(selected);
            DocumentViews.openExternally(path);
            return null;
        }, unused -> {}, this::reportFailure);
    }

    /**
     * Runs an archive operation and applies the completion callback on success.
     *
     * @param <T> type of the value produced by the operation
     * @param message message being processed or text displayed to the user
     * @param operation operation to run or journal entry to recover
     * @param finished callback observing completion of the operation
     */
    private <T> void run(String message, Callable<T> operation, Consumer<T> finished) {
        runWithProgress(message, unused -> operation.call(), finished, this::reportFailure);
    }

    /**
     * Schedules the requested foreground work ahead of the remaining scan.
     *
     * @param <T> type of the value produced by the operation
     * @param operation operation to run or journal entry to recover
     * @param finished callback observing completion of the operation
     * @param failed indication that the attempted operation failed
     */
    private <T> void prioritize(Callable<T> operation, Consumer<T> finished, Consumer<Throwable> failed) {
        var priority = scanPriority;
        priority.beginRead();
        foregroundReads++;
        canCloseArchive.set(false);
        var task = new Task<T>() {
            @Override protected T call() throws Exception {
                try {
                    return operation.call();
                } finally {
                    priority.endRead();
                }
            }
        };
        task.setOnSucceeded(event -> {
            foregroundReads--;
            canCloseArchive.set(foregroundReads == 0);
            if (priority == scanPriority) finished.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            foregroundReads--;
            canCloseArchive.set(foregroundReads == 0);
            if (priority == scanPriority) failed.accept(task.getException());
        });
        Thread.ofVirtual().name("archiver-read").start(task);
    }

    /**
     * Archive operation that can publish progress updates while running.
     *
     * @param <T> type of the value produced by the operation
     */
    @FunctionalInterface
    private interface ProgressOperation<T> {
        /**
         * Performs the background archive operation and publishes textual progress.
         *
         * @param progress callback receiving synchronization or scan progress
         * @return value produced by the supplied operation
         * @throws Exception if the underlying operation cannot be completed
         */
        T call(Consumer<String> progress) throws Exception;
    }

    /**
     * Runs a background operation while exposing its progress in the window.
     *
     * @param <T> type of the value produced by the operation
     * @param message message being processed or text displayed to the user
     * @param operation operation to run or journal entry to recover
     * @param finished callback observing completion of the operation
     * @param failed indication that the attempted operation failed
     */
    private <T> void runWithProgress(String message, ProgressOperation<T> operation, Consumer<T> finished,
                                    Consumer<Throwable> failed) {
        operationBusy.set(true);
        operationStatus.set(message);
        var task = new Task<T>() {
            @Override protected T call() throws Exception {
                return operation.call(this::updateMessage);
            }
        };
        task.messageProperty().addListener((property, old, next) -> {
            if (task.isRunning() && !next.isEmpty()) operationStatus.set(next);
        });
        task.setOnSucceeded(event -> {
            operationBusy.set(false);
            if (!windows.contains(this)) return;
            finished.accept(task.getValue());
            updateStatus();
        });
        task.setOnFailed(event -> {
            operationBusy.set(false);
            if (!windows.contains(this)) return;
            failed.accept(task.getException());
        });
        Thread.ofVirtual().name("archiver-io").start(task);
    }

    /**
     * Presents a failed background operation to the user.
     *
     * @param failure error to report or callback receiving a failure
     */
    private void reportFailure(Throwable failure) {
        updateStatus();
        error("Aktion fehlgeschlagen", failure.getMessage());
    }

    /**
     * Presents an archive failure in a window-owned alert.
     *
     * @param title heading shown above the error message in the alert
     * @param message message being processed or text displayed to the user
     */
    private void error(String title, String message) {
        var alert = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
        alert.initOwner(stage);
        alert.setHeaderText(title);
        alert.showAndWait();
    }

    /**
     * Creates a menu item that invokes the supplied action.
     *
     * @param label human-readable label presented in the interface
     * @param action action to invoke when the command is accepted
     * @return entry targeted by the operation
     */
    private MenuItem item(String label, Runnable action) {
        var item = new MenuItem(label);
        item.disableProperty().bind(operationBusy);
        item.setOnAction(event -> action.run());
        return item;
    }

    /**
     * Returns get for archive browser.
     *
     * @return get for archive browser
     */
    private Snapshot snapshot() {
        return catalogSnapshot.get();
    }

    /** {@inheritDoc} */
    @Override
    public StringProperty statusProperty() { return operationStatus; }

    /** {@inheritDoc} */
    @Override
    public SimpleBooleanProperty busyProperty() { return operationBusy; }

    /** {@inheritDoc} */
    @Override
    public Map<String, Command> windowCommands() {
        var moveAllowed = Bindings.createBooleanBinding(() -> {
            var entry = selectedEntry.get();
            var snapshot = snapshot();
            return entry != null && snapshot != null && snapshot.canMove(entry.path());
        }, selectedEntry, catalogSnapshot);
        return ArchiveWindowCommands.create(operationBusy, browsingDuringScan, archiveVisible, canCloseArchive, initialScan,
                folderSelected, canWrite, selectedEntry.isNotNull(), moveAllowed, this::executeWindowCommand);
    }

    /**
     * Dispatches a named archive command against the current window.
     *
     * @param name name used to register, select or present the item
     */
    private void executeWindowCommand(String name) {
        switch (name) {
            case "open" -> chooseArchive(false);
            case "openReadOnly" -> chooseArchive(true);
            case "closeArchive" -> closeCurrentArchive();
            case "overview" -> showOverview();
            case "refresh" -> scanArchive(false);
            case "rebuild" -> scanArchive(true);
            case "importFile" -> chooseImport(false);
            case "singleFile" -> chooseImport(true);
            case "preferences" -> editPreferences();
            case "find" -> findIn(stage);
            case "rules" -> editRules();
            case "naming" -> editNaming();
            case "tags" -> editTags();
            case "move" -> move();
            case "duplicate" -> duplicateSelected();
            case "pending" -> assign();
            case "showFile" -> showFile(selectedEntry.get(), null);
            case "showPlace" -> showPlace();
            case "openFile" -> openFile();
            case "slideshow" -> startFolderSlideshow();
            case "manageMail" -> manageMail();
            case "trash" -> showTrash();
            default -> throw new IllegalArgumentException("Unknown window command " + name);
        }
    }

    /** Commands and derived output for one archive window. */
    @Getter
    public static final class WindowViewModel extends ViewModel {
        /** Window that owns the controls or operation. */
        private final ArchiveWindowModel window;
        /** Status text shared between the running archive operation and the window model. */
        @Getter(lombok.AccessLevel.NONE)
        private final StringProperty operationStatus;
        /** Blocks conflicting window commands while a background archive operation runs. */
        @Getter(lombok.AccessLevel.NONE)
        private final SimpleBooleanProperty operationBusy;
        /** Command for the open action in archive browser. */
        private final Command open;
        /** Command for the open read only action in archive browser. */
        private final Command openReadOnly;
        /** Command for the close archive action in archive browser. */
        private final Command closeArchive;
        /** Dockable containing the archive's overview and navigation controls. */
        private final Command overview;
        /** Command for the refresh action in archive browser. */
        private final Command refresh;
        /** Command for the rebuild action in archive browser. */
        private final Command rebuild;
        /** Command for the import file action in archive browser. */
        private final Command importFile;
        /** Command for the single file action in archive browser. */
        private final Command singleFile;
        /** Command for the preferences action in archive browser. */
        private final Command preferences;
        /** Command for the find action in archive browser. */
        private final Command find;
        /** Command for the rules action in archive browser. */
        private final Command rules;
        /** Command for the naming action in archive browser. */
        private final Command naming;
        /** Command for the tags action in archive browser. */
        private final Command tags;
        /** Command for the move action in archive browser. */
        private final Command move;
        /** Command for the duplicate action in archive browser. */
        private final Command duplicate;
        /** Current work or input awaiting completion. */
        private final Command pending;
        /** Command for the show file action in archive browser. */
        private final Command showFile;
        /** Command for the show place action in archive browser. */
        private final Command showPlace;
        /** Command for the open file action in archive browser. */
        private final Command openFile;
        /** Command for the slideshow action in archive browser. */
        private final Command slideshow;
        /** Command for the manage mail action in archive browser. */
        private final Command manageMail;
        /** Command for the trash action in archive browser. */
        private final Command trash;

        /**
         * Initializes the window view model for archive browser with the supplied browser.
         *
         * @param browser archive window driving the interaction
         */
        public WindowViewModel(ArchiveBrowser browser) {
            this((ArchiveWindowModel) browser);
        }

        /**
         * Initializes the window view model for archive browser with the supplied window.
         *
         * @param window window that owns the controls or operation
         */
        public WindowViewModel(ArchiveWindowModel window) {
            super(window);
            this.window = window;
            operationStatus = window.statusProperty();
            operationBusy = window.busyProperty();
            var commands = window.windowCommands();
            open = java.util.Objects.requireNonNull(commands.get("open"), "open");
            openReadOnly = java.util.Objects.requireNonNull(commands.get("openReadOnly"), "openReadOnly");
            closeArchive = java.util.Objects.requireNonNull(commands.get("closeArchive"), "closeArchive");
            overview = java.util.Objects.requireNonNull(commands.get("overview"), "overview");
            refresh = java.util.Objects.requireNonNull(commands.get("refresh"), "refresh");
            rebuild = java.util.Objects.requireNonNull(commands.get("rebuild"), "rebuild");
            importFile = java.util.Objects.requireNonNull(commands.get("importFile"), "importFile");
            singleFile = java.util.Objects.requireNonNull(commands.get("singleFile"), "singleFile");
            preferences = java.util.Objects.requireNonNull(commands.get("preferences"), "preferences");
            find = java.util.Objects.requireNonNull(commands.get("find"), "find");
            rules = java.util.Objects.requireNonNull(commands.get("rules"), "rules");
            naming = java.util.Objects.requireNonNull(commands.get("naming"), "naming");
            tags = java.util.Objects.requireNonNull(commands.get("tags"), "tags");
            move = java.util.Objects.requireNonNull(commands.get("move"), "move");
            duplicate = java.util.Objects.requireNonNull(commands.get("duplicate"), "duplicate");
            pending = java.util.Objects.requireNonNull(commands.get("pending"), "pending");
            showFile = java.util.Objects.requireNonNull(commands.get("showFile"), "showFile");
            showPlace = java.util.Objects.requireNonNull(commands.get("showPlace"), "showPlace");
            openFile = java.util.Objects.requireNonNull(commands.get("openFile"), "openFile");
            slideshow = java.util.Objects.requireNonNull(commands.get("slideshow"), "slideshow");
            manageMail = java.util.Objects.requireNonNull(commands.get("manageMail"), "manageMail");
            trash = java.util.Objects.requireNonNull(commands.get("trash"), "trash");

        }

        /**
         * Exposes browser to the archive browser caller.
         *
         * @return archive window that owns these presentation controls
         */
        public ArchiveBrowser getBrowser() {
            return window instanceof ArchiveBrowser browser ? browser : null;
        }

        /**
         * Exposes observable busy for bindings in archive browser.
         *
         * @return the observable busy used by the view
         */
        public SimpleBooleanProperty busyProperty() {
            return operationBusy;
        }

        /**
         * Exposes observable status for bindings in archive browser.
         *
         * @return the observable status used by the view
         */
        public StringProperty statusProperty() {
            return operationStatus;
        }
    }

    /**
     * Parses the entered filename extensions into a set.
     *
     * @param text text to parse, index or display
     * @return distinct matching values
     */
    private static Set<String> formats(String text) {
        return Arrays.stream(text.split("[,\\s]+")).filter(value -> !value.isBlank())
                .collect(Collectors.toSet());
    }
}
