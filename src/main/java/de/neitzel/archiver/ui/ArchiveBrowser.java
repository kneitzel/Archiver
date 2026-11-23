package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.archive.MailAccounts.LegacyCandidate;
import de.neitzel.archiver.core.FolderRules;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.Pending;
import de.neitzel.archiver.core.LocalArchive.Snapshot;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.fx.docking.DockGroupDefinition;
import de.neitzel.fx.docking.DockLayout;
import de.neitzel.fx.docking.Dockable;
import de.neitzel.fx.docking.DockableId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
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
import javafx.scene.control.ButtonBar;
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

public final class ArchiveBrowser extends Application {
    private static final String DOCUMENTS = "messages";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());
    private record Scan(Snapshot snapshot, MailAccounts mail, List<LegacyCandidate> legacy, String warning) {}

    private record LegacyResult(Snapshot snapshot, List<String> failures) {}

    private TreeView<Folder> folders;
    private final SimpleBooleanProperty archiveVisible = new SimpleBooleanProperty();
    private final SimpleBooleanProperty folderSelected = new SimpleBooleanProperty();
    private final SimpleBooleanProperty canCloseArchive = new SimpleBooleanProperty(true);
    private final ViewModelContext windowModels = new ViewModelContext();
    private LoadedView windowView;
    private final javafx.beans.property.SimpleObjectProperty<Entry> selectedEntry =
            new javafx.beans.property.SimpleObjectProperty<>();
    private final Map<Dockable, FolderContents> folderTabs = new java.util.LinkedHashMap<>();
    private final Set<DocumentDetails> documentDetails = new HashSet<>();
    private final Map<Dockable, DocumentDetails> pictureTabs = new java.util.LinkedHashMap<>();
    private FolderContents activeContents;
    private long folderTabSequence;
    private long documentTabSequence;
    private String hiddenFiles = UserSettings.DEFAULT_HIDDEN_FILES;
    private Set<String> hiddenEntries = Set.of();
    private final StringProperty status = new SimpleStringProperty("Öffne einen Ordner als Archiv.");
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final SimpleBooleanProperty browsingDuringScan = new SimpleBooleanProperty();
    private final SimpleBooleanProperty initialScan = new SimpleBooleanProperty();
    private final Map<String, LocalArchive.FolderListing> folderListings = new HashMap<>();
    private final Set<String> requestedFolders = new HashSet<>();
    private final Set<String> openingDocuments = new HashSet<>();
    private ScanPriority scanPriority = new ScanPriority();
    private int foregroundReads;
    private final SimpleBooleanProperty canWrite = new SimpleBooleanProperty();
    private final UserSettings settings;
    private final FolderViewSettings folderViewSettings;
    private final Set<ArchiveBrowser> windows;
    private ArchiveWorkspace workspace;
    private Dockable overview;
    private Dockable trashTab;
    private TrashPane trashPane;
    private boolean viewingTrash;
    private Button trashButton;
    private Stage stage;
    private LocalArchive archive;
    private final ObjectProperty<Snapshot> catalogSnapshot = new SimpleObjectProperty<>();
    private MailAccounts mailAccounts;
    private boolean catalogRefreshFailed;
    private final Set<LegacyCandidate> postponed = new HashSet<>();

    public ArchiveBrowser() {
        this(new java.util.LinkedHashSet<>(), MailLanguage.SETTINGS, new FolderViewSettings(MailLanguage.SETTINGS));
    }

    private ArchiveBrowser(Set<ArchiveBrowser> windows, UserSettings settings, FolderViewSettings folderViewSettings) {
        this.windows = windows;
        this.settings = settings;
        this.folderViewSettings = folderViewSettings;
    }

    @Override
    public void start(Stage window) {
        initializeWindow(window);
        startArguments();
    }

    private void initializeWindow(Stage window) {
        stage = window;
        windows.add(this);
        stage.addEventFilter(WindowEvent.WINDOW_CLOSE_REQUEST, event -> {
            if (busy.get() || foregroundReads > 0) event.consume();
        });
        stage.addEventHandler(WindowEvent.WINDOW_HIDDEN, event -> disposeWindow());
        stage.getIcons().add(new Image(ArchiveBrowser.class.getResource("/icon.png").toExternalForm()));
        try {
            var expression = settings.hiddenFiles();
            java.util.regex.Pattern.compile(expression);
            hiddenFiles = expression;
        } catch (IOException | IllegalArgumentException failure) {
            status.set("Versteckte Dateien konnten nicht geladen werden · " + failure.getMessage());
        }
        var context = new ApplicationContext(ArchiveWindowController.class);
        try {
            windowView = ViewLoader.load(ArchiveBrowser.class.getResource("ArchiveWindow.fxml"), this,
                    context, windowModels);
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

    void configureWindow(TreeView<Folder> folders, Button trashButton, de.neitzel.fx.docking.DockPane dockPane) {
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
        var dockLayout = new DockLayout();
        dockLayout.setCenter(new DockGroupDefinition(DOCUMENTS));
        workspace = new ArchiveWorkspace(dockPane, dockLayout);
        ArchiveIcons.TRASH.install(trashButton, "Papierkorb öffnen");
    }

    void releaseWindowControls() {
        archiveVisible.unbind();
        folderSelected.unbind();
        folders.setCellFactory(null);
        folders.setOnKeyPressed(null);
    }

    private void startFolderSlideshow() {
        showSlideshow(activeContents == null ? selectedFolder().path() : activeContents.folderPath(), null);
    }

    private void initializeWorkspace() {
        workspace.attach(stage, this::floatingMenu);
        var contents = createContents();
        overview = new Dockable(new DockableId("archive-overview"), contents);
        folderTabs.put(overview, contents);
        workspace.onActivation(this::activateContents);
        overview.setTitle("Archiv");
        overview.setMainWindowOnly(true);
        workspace.show(overview, DOCUMENTS);
    }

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

    private void restoreArchive(boolean readOnly) {
        try {
            var recent = settings.archives();
            if (!recent.isEmpty()) {
                var last = recent.getFirst();
                if (Files.isDirectory(last.path())) {
                    openArchive(last.path(), readOnly || last.readOnly(), null);
                } else {
                    status.set("Das zuletzt geöffnete Archiv ist derzeit nicht verfügbar.");
                }
            }
        } catch (IOException failure) {
            error("Archivhistorie konnte nicht geladen werden", failure.getMessage());
        }
    }

    void populateRecent(Menu recent) {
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

    private MenuItem overviewItem() {
        return item("Archivübersicht anzeigen", this::showOverview);
    }

    private void showOverview() {
        if (!workspace.activate(overview.getId().value())) {
            workspace.show(overview, DOCUMENTS);
        }
    }

    private MenuBar floatingMenu(Window window) {
        var close = new MenuItem("Fenster schließen");
        close.setAccelerator(new KeyCodeCombination(KeyCode.W, KeyCombination.SHORTCUT_DOWN));
        close.setOnAction(event -> window.fireEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSE_REQUEST)));
        var menu = new MenuBar(new Menu("Archiv", null, overviewItem(), closeArchiveItem(), close),
                new Menu("Bearbeiten", null, findItem(window)));
        menu.setUseSystemMenuBar(true);
        return menu;
    }

    private MenuItem findItem(Window window) {
        var find = new MenuItem("Suchen …");
        find.setAccelerator(new KeyCodeCombination(KeyCode.F, KeyCombination.SHORTCUT_DOWN));
        var command = new Command(archiveVisible.and(initialScan.not()), () -> findIn(window));
        var registration = CommandBindings.bind(find, command);
        window.addEventHandler(WindowEvent.WINDOW_HIDDEN, event -> registration.close());
        return find;
    }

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

    private static boolean belongsTo(FolderContents contents, Window window) {
        return contents != null && contents.getScene() != null && contents.getScene().getWindow() == window;
    }

    private void chooseArchive(boolean readOnly) {
        chooseArchive(readOnly, null);
    }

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

    private void openArchive(Path path, boolean readOnly, Path incoming) {
        if (archive != null) {
            var additional = new ArchiveBrowser(windows, settings, folderViewSettings);
            additional.initializeWindow(new Stage());
            additional.loadArchive(path, readOnly, incoming, true);
        } else {
            loadArchive(path, readOnly, incoming, false);
        }
    }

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
            postponed.clear();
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
                error("Archivhistorie konnte nicht gespeichert werden", opened.settingsFailure().getMessage());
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

    private MenuItem closeArchiveItem() {
        var close = item("Archiv schließen", this::closeCurrentArchive);
        close.disableProperty().bind(busy.or(folders.rootProperty().isNull()));
        return close;
    }

    private void closeCurrentArchive() {
        if (archive == null || busy.get() || foregroundReads > 0) return;
        if (windows.size() > 1) {
            workspace.quit();
            return;
        }
        busy.set(true);
        workspace.closeSession().whenComplete((result, failure) -> {
            busy.set(false);
            if (failure != null) {
                error("Archiv konnte nicht geschlossen werden", failure.getMessage());
            } else if (result instanceof de.neitzel.fx.docking.CloseResult.Closed) {
                releaseArchive();
                status.set("Öffne einen Ordner als Archiv.");
                stage.setTitle("Archiver");
                initializeWorkspace();
            }
        });
    }

    private void scanArchive(boolean rebuild) {
        scanArchive(rebuild, () -> {});
    }

    private void scanArchive(boolean rebuild, Runnable finished) {
        browsingDuringScan.set(true);
        var priority = scanPriority;
        var source = archive;
        var mail = mailAccounts;
        runWithProgress(rebuild ? "Volltextindex wird neu aufgebaut …" : "Archiv im Hintergrund einlesen …",
                progress -> scan(source, mail, rebuild, progress, priority), scanned -> {
                    browsingDuringScan.set(false);
                    catalogRefreshFailed = false;
                    initialScan.set(false);
                    folderListings.clear();
                    canWrite.set(!source.isReadOnly());
                    showScan(scanned, finished);
                }, failure -> {
                    browsingDuringScan.set(false);
                    catalogRefreshFailed = true;
                    status.set("Aktualisierung fehlgeschlagen");
                    error("Archiv konnte nicht aktualisiert werden", failure.getMessage());
                });
    }

    private static Scan scan(LocalArchive archive, MailAccounts mail, boolean rebuild, Consumer<String> progress,
                             ScanPriority priority) throws IOException, SQLException {
        var snapshot = archive.refresh(rebuild, progress, priority::checkpoint);
        priority.checkpoint();
        if (archive.isReadOnly()) {
            return new Scan(snapshot, null, List.of(), "");
        }
        try {
            progress.accept("Lokale Mail-Altarchive prüfen …");
            var service = mail == null ? new MailAccounts(archive) : mail;
            return new Scan(snapshot, service, service.detectLegacy(snapshot), "");
        } catch (IOException | SQLException failure) {
            return new Scan(snapshot, mail, List.of(), java.util.Objects.toString(failure.getMessage(), "Unbekannter Fehler."));
        }
    }

    private void showScan(Scan scanned, Runnable finished) {
        mailAccounts = scanned.mail();
        show(scanned.snapshot());
        if (!scanned.warning().isEmpty()) {
            error("Mail-Altarchive konnten nicht geprüft werden", scanned.warning());
        }
        var accepted = new ArrayList<LegacyCandidate>();
        var root = archive.getRoot();
        for (var candidate : scanned.legacy()) {
            if (postponed.contains(candidate)) {
                continue;
            }
            var adopt = new ButtonType("Übernehmen", ButtonBar.ButtonData.OK_DONE);
            var later = new ButtonType("Später", ButtonBar.ButtonData.CANCEL_CLOSE);
            String description = "Mailordner: " + root.relativize(candidate.emlRoot())
                    + "\nKonfiguration: " + root.relativize(candidate.source())
                    + "\nDer Serverabgleich bleibt deaktiviert.";
            if (candidate.sourceAccount() == null) {
                description += "\nNach der Neuindizierung kann Archiver den separaten Altindex entfernen.";
            }
            var prompt = new Alert(Alert.AlertType.CONFIRMATION, description, adopt, later);
            prompt.initOwner(stage);
            prompt.setTitle("Mail-Altarchiv erkannt");
            prompt.setHeaderText("Mailkonto „" + candidate.name() + "“ übernehmen?");
            if (prompt.showAndWait().orElse(later) == adopt) {
                accepted.add(candidate);
            } else {
                postponed.add(candidate);
            }
        }
        if (accepted.isEmpty()) {
            finished.run();
            return;
        }
        run("Mailkonten werden übernommen …", () -> {
            var updated = scanned.snapshot();
            var failures = new ArrayList<String>();
            for (var candidate : accepted) {
                try {
                    updated = scanned.mail().importLegacy(candidate).snapshot();
                } catch (IOException | SQLException failure) {
                    failures.add(root.relativize(candidate.emlRoot()) + " · " + failure.getMessage());
                }
            }
            return new LegacyResult(updated, failures);
        }, result -> {
            show(result.snapshot());
            if (!result.failures().isEmpty()) {
                error("Mailkonto konnte nicht vollständig übernommen werden", String.join("\n", result.failures()));
            }
            finished.run();
        });
    }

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

    private void duplicateSelected() {
        showImport(archive.getRoot().resolve(selectedEntry.get().path()), false);
    }

    private Folder selectedFolder() {
        var selected = folders.getSelectionModel().getSelectedItem();
        return selected == null ? snapshot().folders().getFirst() : selected.getValue();
    }

    private java.util.List<Folder> orderedFolders() {
        return snapshot().folders().stream()
                .sorted(Comparator.comparing(Folder::path, String.CASE_INSENSITIVE_ORDER)).toList();
    }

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

    private void editTags() {
        var entry = selectedEntry.get();
        var dialog = new TextInputDialog(String.join(", ", entry.tags()));
        dialog.initOwner(stage);
        dialog.setTitle("Tags bearbeiten");
        dialog.setHeaderText(entry.path());
        dialog.setContentText("Tags, durch Kommas getrennt");
        dialog.showAndWait().ifPresent(text -> updateEntries(() -> archive.setTags(entry, ImportDialog.splitTags(text))));
    }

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

    @FunctionalInterface
    private interface EntryEdit {
        void save() throws Exception;
    }

    private void updateEntries(EntryEdit edit) {
        run("Archiv wird aktualisiert …", () -> {
            edit.save();
            return archive.refresh();
        }, this::showEdited);
    }

    private void showEdited(Snapshot updated) {
        show(updated);
        // Reload after selection, tree and context-menu callbacks have finished.
        // Resolve the tabs at execution time so closed tabs are not reloaded.
        Platform.runLater(() -> folderTabs.values().forEach(FolderContents::reload));
    }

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

    private static String archiveTitle(Path path, boolean readOnly) {
        String location = path.toString();
        if (path.getParent() != null) {
            String parent = path.getParent().toString();
            String separator = path.getFileSystem().getSeparator();
            location = path.getFileName() + " (" + parent + (parent.endsWith(separator) ? "" : separator) + ")";
        }
        return "Archiver – " + location + (readOnly ? " · Schreibgeschützt" : "");
    }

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

    private void showTrash() {
        if (busy.get() || snapshot() == null) return;
        if (trashTab == null) {
            trashPane = new TrashPane(busy, new TrashPane.Actions() {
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
        if (!workspace.activate(trashTab.getId().value())) workspace.show(trashTab, DOCUMENTS);
    }

    private void restoreNext(java.util.ArrayDeque<LocalArchive.TrashItem> remaining) {
        if (busy.get() || archive == null || archive.isReadOnly() || remaining.isEmpty()) return;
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

    private void emptyTrash() {
        if (busy.get() || archive == null || archive.isReadOnly() || snapshot().trashItems().isEmpty()) return;
        var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Alle Einträge im Papierkorb werden endgültig gelöscht. Dieser Vorgang kann nicht rückgängig gemacht werden.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(stage);
        confirm.setHeaderText("Papierkorb mit " + snapshot().trashItems().size() + " Einträgen leeren?");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) mutateFiles(archive::emptyTrash);
    }

    private void purgeTrash(List<LocalArchive.TrashItem> items) {
        if (busy.get() || archive == null || archive.isReadOnly() || items.isEmpty()) return;
        var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                String.join("\n", items.stream().map(LocalArchive.TrashItem::originalPath).toList())
                        + "\n\nDiese Einträge werden endgültig gelöscht, Ordner samt Inhalt. Dieser Vorgang kann nicht rückgängig gemacht werden.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(stage);
        confirm.setHeaderText(items.size() + " ausgewählte Papierkorbeinträge endgültig löschen?");
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK)
            mutateFiles(() -> archive.purgeTrash(items.stream().map(LocalArchive.TrashItem::id).toList()));
    }

    private void updateStatus() {
        if (snapshot() == null || busy.get()) return;
        if (viewingTrash) {
            status.set("Papierkorb · " + snapshot().trashItems().size() + " Einträge · " + snapshot().deletedEntries().size() + " Dateien"
                    + (archive.isReadOnly() ? " · Schreibgeschützt" : ""));
            return;
        }
        if (activeContents == null) return;
        if (!activeContents.searchError().isEmpty()) {
            status.set(activeContents.searchError());
            return;
        }
        status.set(activeContents.resultSummary()
                + (archive.isReadOnly() ? " · Schreibgeschützt" : "")
                + (catalogRefreshFailed ? " · Aktualisierung fehlgeschlagen" : "")
                + (snapshot().newViolations() == 0 ? ""
                : " · Neu erkannte unzulässige Formate: " + snapshot().newViolations()));
    }

    private FolderContents createContents() {
        var contents = new FolderContents(entry -> showFile(entry, null),
                this::openFolderIn, this::showPlace, this::updateStatus, new FolderContents.RowActions() {
            @Override public void open(FolderContents owner, FolderContents.Row row, boolean newTab) {
                if (busy.get() && !browsingDuringScan.get()) return;
                if (row.directory() != null) {
                    if (newTab) openFolder(row.directory(), true);
                    else openFolderIn(owner, row.directory());
                } else showFile(row.entry(), null, newTab);
            }
            @Override public void external(FolderContents.Row row) {
                if (busy.get() && !browsingDuringScan.get()) return;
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
            @Override public boolean busy() { return busy.get() && !browsingDuringScan.get(); }
            @Override public boolean editsBlocked() { return busy.get() || initialScan.get(); }
            @Override public List<Observable> availabilityDependencies() {
                return List.of(busy, browsingDuringScan, initialScan);
            }
            @Override public void slideshow(FolderContents.Row row) {
                if (row.directory() != null) showSlideshow(row.directory().path(), null);
                else showSlideshow(row.entry().folder(), row.entry().path());
            }
        });
        contents.configureViews(folderViewSettings, this::reportFailure);
        return contents;
    }

    private void moveRows(List<FolderContents.Row> rows) {
        if (busy.get() || archive == null || archive.isReadOnly()) return;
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

    private void deleteRows(List<FolderContents.Row> rows) {
        if (busy.get() || archive == null || archive.isReadOnly()) return;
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

    private void mutateFiles(Callable<Snapshot> operation) {
        mutateFiles(operation, () -> {});
    }

    private void mutateFiles(Callable<Snapshot> operation, Runnable relocated) {
        run("Archiv und Volltextindex werden aktualisiert …", operation, updated -> {
            mailAccounts = null;
            relocated.run();
            folderTabs.values().forEach(FolderContents::clearSelection);
            showEdited(updated);
        });
    }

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
                action.disableProperty().bind(busy.and(browsingDuringScan.not()));
                action.setOnAction(event -> showSlideshow(getItem().path(), null));
                return action;
            }

            private MenuItem folderItem(String label, boolean newTab) {
                var action = new MenuItem(label);
                action.disableProperty().bind(busy.and(browsingDuringScan.not()));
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

    private void openFolder(Folder folder, boolean newTab) {
        if (folder == null || snapshot() == null || busy.get() && !browsingDuringScan.get()) return;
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
            workspace.show(tab, DOCUMENTS);
        } else {
            if (activeContents == null) showOverview();
            var target = activeContents == null ? folderTabs.get(overview) : activeContents;
            openFolderIn(target, folder);
        }
    }

    private void openFolderIn(FolderContents target, Folder folder) {
        if (busy.get() && !browsingDuringScan.get()) return;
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

    private void showFile(Entry entry, SearchResult.Place place) {
        showFile(entry, place, false);
    }

    private void showFile(Entry entry, SearchResult.Place place, boolean newTab) {
        if (entry == null || busy.get() && !browsingDuringScan.get()) {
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
            workspace.show(tab, DOCUMENTS);
        }, failure -> {
            openingDocuments.remove(tabKey);
            reportFailure(failure);
        });
    }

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
            workspace.show(tab, DOCUMENTS);
        }, failure -> {
            openingDocuments.remove(requestKey);
            reportFailure(failure);
        });
    }

    private void showSlideshow(String folder, String startPath) {
        if (archive == null || snapshot() == null || busy.get() && !browsingDuringScan.get()) return;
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
            workspace.show(tab, DOCUMENTS);
        }, this::reportFailure);
    }

    private DocumentDetails details(LocalArchive source, Entry entry) {
        var details = new DocumentDetails(source, entry, busy, this::changeTag);
        documentDetails.add(details);
        refreshDocumentDetails();
        return details;
    }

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
                    && !LocalArchive.isDeleted(current), busy);
        }
    }

    private void changeTag(DocumentDetails editor, String tag, boolean add) {
        var source = editor.archive();
        String id = editor.entry().id();
        if (busy.get() || source != archive || archive.isReadOnly()) return;
        snapshot().entries().stream().filter(entry -> entry.id().equals(id)).findFirst().ifPresent(entry ->
                run("Tags werden gespeichert …", () -> source.changeTag(entry, tag, add), updated -> {
                    var entries = snapshot().entries().stream().map(current -> current.id().equals(id)
                            ? current.withTags(updated) : current).toList();
                    catalogSnapshot.set(new Snapshot(snapshot().folders(), entries, snapshot().newViolations(), snapshot().pending(),
                            snapshot().serverBoundPaths(), snapshot().deletedEntries(), snapshot().trashItems()));
                    refreshContents();
                    if (add && documentDetails.contains(editor) && editor.entry().id().equals(id)) editor.clearInput();
                }));
    }

    @Override public void stop() {
        List.copyOf(windows).forEach(ArchiveBrowser::disposeWindow);
    }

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
        postponed.clear();
        hiddenEntries = Set.of();
        canWrite.set(false);
        folders.setRoot(null);
        trashButton.setText("");
        if (previous != null) closeArchive(previous);
    }

    private static void closeArchive(LocalArchive archive) {
        Thread.ofVirtual().name("archiver-close-index").start(() -> {
            try {
                archive.close();
            } catch (java.sql.SQLException ignored) {
                // The session has already been closed by the user.
            }
        });
    }

    private void editRules() {
        editRules(selectedFolder());
    }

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

    private void openFile() {
        openFile(selectedEntry.get());
    }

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

    private <T> void run(String message, Callable<T> operation, Consumer<T> finished) {
        runWithProgress(message, unused -> operation.call(), finished, this::reportFailure);
    }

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

    @FunctionalInterface
    private interface ProgressOperation<T> {
        T call(Consumer<String> progress) throws Exception;
    }

    private <T> void runWithProgress(String message, ProgressOperation<T> operation, Consumer<T> finished,
                                    Consumer<Throwable> failed) {
        busy.set(true);
        status.set(message);
        var task = new Task<T>() {
            @Override protected T call() throws Exception {
                return operation.call(this::updateMessage);
            }
        };
        task.messageProperty().addListener((property, old, next) -> {
            if (task.isRunning() && !next.isEmpty()) status.set(next);
        });
        task.setOnSucceeded(event -> {
            busy.set(false);
            if (!windows.contains(this)) return;
            finished.accept(task.getValue());
            updateStatus();
        });
        task.setOnFailed(event -> {
            busy.set(false);
            if (!windows.contains(this)) return;
            failed.accept(task.getException());
        });
        Thread.ofVirtual().name("archiver-io").start(task);
    }

    private void reportFailure(Throwable failure) {
        updateStatus();
        error("Aktion fehlgeschlagen", failure.getMessage());
    }

    private void error(String title, String message) {
        var alert = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
        alert.initOwner(stage);
        alert.setHeaderText(title);
        alert.showAndWait();
    }

    private MenuItem item(String label, Runnable action) {
        var item = new MenuItem(label);
        item.disableProperty().bind(busy);
        item.setOnAction(event -> action.run());
        return item;
    }

    private Snapshot snapshot() {
        return catalogSnapshot.get();
    }

    /** Commands and derived output for one archive window. */
    @Getter
    public static final class WindowViewModel extends ViewModel {
        private final ArchiveBrowser browser;
        @Getter(lombok.AccessLevel.NONE)
        private final StringProperty status;
        @Getter(lombok.AccessLevel.NONE)
        private final SimpleBooleanProperty busy;
        private final Command open;
        private final Command openReadOnly;
        private final Command closeArchive;
        private final Command overview;
        private final Command refresh;
        private final Command rebuild;
        private final Command importFile;
        private final Command singleFile;
        private final Command preferences;
        private final Command find;
        private final Command rules;
        private final Command naming;
        private final Command tags;
        private final Command move;
        private final Command duplicate;
        private final Command pending;
        private final Command showFile;
        private final Command showPlace;
        private final Command openFile;
        private final Command slideshow;
        private final Command manageMail;
        private final Command trash;

        public WindowViewModel(ArchiveBrowser browser) {
            super(browser);
            this.browser = browser;
            status = browser.status;
            busy = browser.busy;
            var idle = browser.busy.not();
            var read = idle.or(browser.browsingDuringScan);
            var archiveReady = idle.and(browser.archiveVisible);
            var readEntry = read.and(browser.selectedEntry.isNotNull());
            var edit = idle.and(browser.canWrite);
            var editEntry = edit.and(browser.selectedEntry.isNotNull());
            var moveAllowed = Bindings.createBooleanBinding(() -> {
                var entry = browser.selectedEntry.get();
                var snapshot = browser.snapshot();
                return entry != null && snapshot != null && snapshot.canMove(entry.path());
            }, browser.selectedEntry, browser.catalogSnapshot);
            open = new Command(idle, () -> browser.chooseArchive(false));
            openReadOnly = new Command(idle, () -> browser.chooseArchive(true));
            closeArchive = new Command(archiveReady.and(browser.canCloseArchive), browser::closeCurrentArchive);
            overview = new Command(idle, browser::showOverview);
            refresh = new Command(archiveReady, () -> browser.scanArchive(false));
            rebuild = new Command(archiveReady, () -> browser.scanArchive(true));
            importFile = new Command(edit, () -> browser.chooseImport(false));
            singleFile = new Command(edit, () -> browser.chooseImport(true));
            preferences = new Command(idle, browser::editPreferences);
            find = new Command(browser.archiveVisible.and(browser.initialScan.not()), () -> browser.findIn(browser.stage));
            rules = new Command(idle.and(browser.folderSelected), browser::editRules);
            naming = new Command(edit, browser::editNaming);
            tags = new Command(editEntry, browser::editTags);
            move = new Command(editEntry.and(moveAllowed), browser::move);
            duplicate = new Command(editEntry, browser::duplicateSelected);
            pending = new Command(edit, browser::assign);
            showFile = new Command(readEntry, () -> browser.showFile(browser.selectedEntry.get(), null));
            showPlace = new Command(readEntry, browser::showPlace);
            openFile = new Command(readEntry, browser::openFile);
            slideshow = new Command(read.and(browser.archiveVisible), browser::startFolderSlideshow);
            manageMail = new Command(edit, browser::manageMail);
            trash = new Command(archiveReady, browser::showTrash);
        }

        public SimpleBooleanProperty busyProperty() {
            return busy;
        }

        public StringProperty statusProperty() {
            return status;
        }
    }

    private static Set<String> formats(String text) {
        return Arrays.stream(text.split("[,\\s]+")).filter(value -> !value.isBlank())
                .collect(Collectors.toSet());
    }
}
