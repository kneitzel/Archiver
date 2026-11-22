package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.core.FolderRules;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.Pending;
import de.neitzel.archiver.core.LocalArchive.Snapshot;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.archiver.document.DocumentContent;
import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.Scene;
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
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import javafx.util.StringConverter;

public final class ArchiveBrowser extends Application {
    private static final DateTimeFormatter DATE = DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault());

    private final TreeView<Folder> folders = new TreeView<>();
    private final TableView<Entry> files = new TableView<>();
    private final TextField filter = new TextField();
    private final TextField tagFilter = new TextField();
    private final CheckBox wholeArchive = new CheckBox("Gesamtes Archiv");
    private final PauseTransition queryDelay = new PauseTransition(Duration.millis(220));
    private Map<String, SearchResult> results = Map.of();
    private String lookedUp = "";
    private long searchRevision;
    private final CheckBox onlyDisallowed = new CheckBox("Nur nicht erlaubte Formate");
    private final Label status = new Label("Öffne einen Ordner als Archiv.");
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final SimpleBooleanProperty canWrite = new SimpleBooleanProperty();
    private Stage stage;
    private LocalArchive archive;
    private Snapshot snapshot;
    private MailAccounts mailAccounts;

    @Override
    public void start(Stage window) {
        stage = window;
        var open = item("Archiv öffnen …", () -> chooseArchive(false));
        open.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN));
        var openReadOnly = item("Archiv schreibgeschützt öffnen …", () -> chooseArchive(true));
        var refresh = item("Neu einlesen", () -> run("Archiv wird eingelesen …", archive::refresh, this::show));
        refresh.setAccelerator(new KeyCodeCombination(KeyCode.R, KeyCombination.SHORTCUT_DOWN));
        refresh.disableProperty().bind(busy.or(folders.rootProperty().isNull()));
        var rebuild = item("Volltextindex neu aufbauen", () ->
                run("Volltextindex wird neu aufgebaut …", archive::rebuildSearchIndex, this::show));
        rebuild.disableProperty().bind(refresh.disableProperty());
        var editRules = item("Ordnerregeln …", this::editRules);
        editRules.disableProperty().bind(busy.or(folders.getSelectionModel().selectedItemProperty().isNull()));
        var showFile = item("Datei öffnen", () -> showFile(null));
        showFile.disableProperty().bind(busy.or(files.getSelectionModel().selectedItemProperty().isNull()));
        var showPlace = item("Zur Fundstelle …", this::showPlace);
        showPlace.disableProperty().bind(showFile.disableProperty());
        var openFile = item("Datei extern öffnen", this::openFile);
        openFile.disableProperty().bind(busy.or(files.getSelectionModel().selectedItemProperty().isNull()));
        var importFile = writableItem("Datei importieren …", () -> chooseImport(false), false);
        importFile.setAccelerator(new KeyCodeCombination(KeyCode.I, KeyCombination.SHORTCUT_DOWN));
        var singleFile = writableItem("SingleFile-Datei übernehmen …", () -> chooseImport(true), false);
        var naming = writableItem("Namensregeln …", this::editNaming, false);
        var tags = writableItem("Tags bearbeiten …", this::editTags, true);
        var move = writableItem("Verschieben oder umbenennen …", this::move, true);
        var duplicate = writableItem("Kopie ablegen …", () -> showImport(
                archive.getRoot().resolve(files.getSelectionModel().getSelectedItem().path()), false), true);
        var pending = writableItem("Frühere Archiveinträge zuordnen …", this::assign, false);
        var archiveMenu = new Menu("Archiv", null, open, openReadOnly, refresh, rebuild, importFile, singleFile);
        var editMenu = new Menu("Bestand", null, editRules, naming, tags, move, duplicate, pending,
                showFile, showPlace, openFile);
        var manageMail = writableItem("Mailkonten verwalten …", this::manageMail, false);
        var menu = new MenuBar(archiveMenu, editMenu, new Menu("Mail", null, manageMail));
        menu.setUseSystemMenuBar(true);

        folders.setCellFactory(tree -> new TreeCell<>() {
            @Override
            protected void updateItem(Folder folder, boolean empty) {
                super.updateItem(folder, empty);
                setText(empty || folder == null ? null : folder.name());
            }
        });
        folders.getSelectionModel().selectedItemProperty().addListener((property, before, after) -> filter());
        files.getColumns().setAll(java.util.List.of(
                column("Relativer Pfad", Entry::path, 220),
                column("Tags", entry -> String.join(", ", entry.tags()), 115),
                column("Volltextstatus", Entry::searchStatus, 178),
                column("Ersterfassung", entry -> entry.firstSeen() == null ? "" : DATE.format(entry.firstSeen()), 145),
                column("Ordnerregel", entry -> entry.allowed() ? "" : LocalArchive.DISALLOWED_FORMAT, 150),
                column("Textausschnitt", entry -> results.containsKey(entry.id()) ? results.get(entry.id()).snippet() : "", 240)));
        files.setPlaceholder(new Label("Keine Dateien in dieser Auswahl."));
        files.setRowFactory(table -> {
            var row = new TableRow<Entry>();
            row.setOnMouseClicked(event -> {
                if (!row.isEmpty() && event.getClickCount() == 2 && !busy.get()) {
                    showFile(null);
                }
            });
            return row;
        });
        files.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && !busy.get()) {
                showFile(null);
                event.consume();
            }
        });

        filter.setPromptText("Volltext oder Dateiname");
        filter.setAccessibleText("Volltextsuche");
        filter.textProperty().addListener((property, before, after) -> requestSearch());
        filter.setOnAction(event -> {
            queryDelay.stop();
            executeSearch();
        });
        queryDelay.setOnFinished(event -> executeSearch());
        tagFilter.setPromptText("Tags (alle, durch Kommas getrennt)");
        tagFilter.setAccessibleText("Tag-Filter");
        tagFilter.textProperty().addListener((property, before, after) -> filter());
        wholeArchive.selectedProperty().addListener((property, before, after) -> filter());
        onlyDisallowed.selectedProperty().addListener((property, before, after) -> filter());
        var places = new Button("Zur Fundstelle …");
        places.disableProperty().bind(showFile.disableProperty());
        places.setOnAction(event -> showPlace());
        var queries = new HBox(10, filter, tagFilter, places);
        var options = new HBox(12, wholeArchive, onlyDisallowed);
        HBox.setHgrow(filter, Priority.ALWAYS);
        HBox.setHgrow(tagFilter, Priority.ALWAYS);
        var content = new VBox(10, queries, options, files);
        content.setPadding(new Insets(12));
        VBox.setVgrow(files, Priority.ALWAYS);
        var split = new SplitPane(folders, content);
        split.setDividerPositions(0.18);
        var layout = new BorderPane(split, menu, null, status, null);
        BorderPane.setMargin(status, new Insets(5, 12, 9, 12));
        stage.setScene(new Scene(layout, 1330, 690));
        stage.setTitle("Archiver");
        stage.show();

        startArguments();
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
        }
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
        record Opened(LocalArchive archive, Snapshot snapshot) {}
        run("Archiv wird geöffnet …", () -> {
            var opened = new LocalArchive(path, readOnly);
            try {
                return new Opened(opened, opened.refresh());
            } catch (Exception failure) {
                try {
                    opened.close();
                } catch (Exception closing) {
                    failure.addSuppressed(closing);
                }
                throw failure;
            }
        }, opened -> {
            var previous = archive;
            archive = opened.archive();
            mailAccounts = null;
            if (previous != null) {
                closeArchive(previous);
            }
            canWrite.set(!archive.isReadOnly());
            folders.setRoot(null);
            show(opened.snapshot());
            if (incoming != null) {
                showImport(incoming, true);
            }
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

    private Folder selectedFolder() {
        var selected = folders.getSelectionModel().getSelectedItem();
        return selected == null ? snapshot.folders().getFirst() : selected.getValue();
    }

    private java.util.List<Folder> orderedFolders() {
        return snapshot.folders().stream()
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
        var entry = files.getSelectionModel().getSelectedItem();
        var dialog = new TextInputDialog(String.join(", ", entry.tags()));
        dialog.initOwner(stage);
        dialog.setTitle("Tags bearbeiten");
        dialog.setHeaderText(entry.path());
        dialog.setContentText("Tags, durch Kommas getrennt");
        dialog.showAndWait().ifPresent(text -> updateEntries(() -> archive.setTags(entry, ImportDialog.splitTags(text))));
    }

    private void move() {
        var entry = files.getSelectionModel().getSelectedItem();
        var origin = snapshot.folders().stream().filter(folder -> folder.path().equals(entry.folder()))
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
            updateEntries(() -> archive.move(entry, target, filename));
        }
    }

    private void assign() {
        if (snapshot.pending().isEmpty()) {
            var notice = new Alert(Alert.AlertType.INFORMATION, "Es gibt keine früheren Archiveinträge.", ButtonType.OK);
            notice.initOwner(stage);
            notice.showAndWait();
            return;
        }
        var previous = new ComboBox<Pending>();
        previous.getItems().setAll(snapshot.pending().stream()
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
        current.getItems().setAll(snapshot.entries().stream().sorted(Comparator.comparing(Entry::path)).toList());
        current.setConverter(new StringConverter<>() {
            @Override public String toString(Entry entry) {
                return entry == null ? "" : entry.path();
            }
            @Override public Entry fromString(String text) {
                throw new UnsupportedOperationException();
            }
        });
        current.setValue(files.getSelectionModel().getSelectedItem());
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
        }, this::show);
    }

    private void show(Snapshot updated) {
        String selected = folders.getSelectionModel().getSelectedItem() == null
                ? "" : folders.getSelectionModel().getSelectedItem().getValue().path();
        var expanded = new java.util.HashSet<String>();
        rememberExpanded(folders.getRoot(), expanded);
        snapshot = updated;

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
        items.values().forEach(item -> item.getChildren().sort(byName));
        folders.setRoot(items.get(""));
        folders.getSelectionModel().select(items.getOrDefault(selected, items.get("")));
        stage.setTitle("Archiver – " + archive.getRoot()
                + (archive.isReadOnly() ? " (schreibgeschützt)" : ""));
        files.refresh();
        requestSearch();
    }

    private static void rememberExpanded(TreeItem<Folder> item, Set<String> paths) {
        if (item != null) {
            if (item.isExpanded()) {
                paths.add(item.getValue().path());
            }
            for (var child : item.getChildren()) {
                rememberExpanded(child, paths);
            }
        }
    }

    private void filter() {
        if (snapshot == null) {
            return;
        }
        var selected = folders.getSelectionModel().getSelectedItem();
        String folder = selected == null || wholeArchive.isSelected() ? "" : selected.getValue().path();
        String query = filter.getText().strip();
        var tags = ImportDialog.splitTags(tagFilter.getText());
        if (!query.equals(lookedUp)) {
            return;
        }
        var visible = snapshot.entries().stream()
                .filter(entry -> folder.isEmpty() || entry.folder().equals(folder)
                        || entry.folder().startsWith(folder + "/"))
                .filter(entry -> !onlyDisallowed.isSelected() || !entry.allowed())
                .filter(entry -> entry.tags().containsAll(tags))
                .filter(entry -> query.isEmpty() || results.containsKey(entry.id()))
                .sorted(Comparator.comparing(Entry::path, String.CASE_INSENSITIVE_ORDER))
                .toList();
        var previous = files.getSelectionModel().getSelectedItem();
        files.getItems().setAll(visible);
        files.sort();
        if (previous != null) {
            visible.stream().filter(entry -> entry.id().equals(previous.id())).findFirst()
                    .ifPresent(files.getSelectionModel()::select);
        }
        if (!busy.get()) {
            status.setText(visible.size() + " Dateien"
                    + (archive.isReadOnly() ? " · Schreibgeschützt" : "")
                    + (snapshot.newViolations() == 0 ? ""
                    : " · Neu erkannte unzulässige Formate: " + snapshot.newViolations()));
        }
    }

    private void manageMail() {
        run("Mailkonten werden geladen …", () -> mailAccounts == null ? new MailAccounts(archive) : mailAccounts,
                accounts -> {
                    mailAccounts = accounts;
                    var dialog = new MailDialog(stage, accounts, selectedFolder().path());
                    dialog.show();
                    if (dialog.changed()) {
                        run("Archiv wird eingelesen …", archive::refresh, this::show);
                    }
                });
    }

    private void requestSearch() {
        searchRevision++;
        String query = filter.getText().strip();
        if (query.isEmpty()) {
            queryDelay.stop();
            lookedUp = "";
            results = Map.of();
            filter();
        } else {
            lookedUp = "";
            queryDelay.playFromStart();
        }
    }

    private void executeSearch() {
        if (archive == null || filter.getText().isBlank()) {
            return;
        }
        String query = filter.getText().strip();
        LocalArchive source = archive;
        long revision = ++searchRevision;
        var task = new Task<Map<String, SearchResult>>() {
            @Override protected Map<String, SearchResult> call() throws Exception {
                return source.search(query);
            }
        };
        task.setOnSucceeded(event -> {
            if (archive == source && revision == searchRevision) {
                results = task.getValue();
                lookedUp = query;
                filter();
                files.refresh();
            }
        });
        task.setOnFailed(event -> {
            if (archive == source && revision == searchRevision) {
                status.setText("Volltextsuche fehlgeschlagen: " + task.getException().getMessage());
            }
        });
        Thread.ofVirtual().name("archiver-search").start(task);
    }

    private void showPlace() {
        var entry = files.getSelectionModel().getSelectedItem();
        if (entry == null) {
            return;
        }
        var result = filter.getText().strip().equals(lookedUp) ? results.get(entry.id()) : null;
        if (result == null || result.places().isEmpty()) {
            showFile(null);
        } else if (result.places().size() == 1) {
            showFile(result.places().getFirst());
        } else {
            var choices = new ChoiceDialog<SearchResult.Place>(result.places().getFirst(), result.places());
            choices.initOwner(stage);
            choices.setTitle("Zur Fundstelle");
            choices.setHeaderText(entry.name());
            choices.setContentText("Fundstelle");
            choices.getDialogPane().setMinWidth(600);
            choices.showAndWait().ifPresent(this::showFile);
        }
    }

    private void showFile(SearchResult.Place place) {
        var entry = files.getSelectionModel().getSelectedItem();
        if (entry == null) {
            return;
        }
        if (!DocumentContent.supported(entry.extension())) {
            openFile();
            return;
        }
        LocalArchive source = archive;
        run("Dokument wird geöffnet …", () -> DocumentWindow.prepare(source, entry, place), document ->
                DocumentWindow.show(stage, document));
    }

    @Override public void stop() {
        queryDelay.stop();
        if (archive != null) {
            closeArchive(archive);
        }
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
        var folder = folders.getSelectionModel().getSelectedItem().getValue();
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
        form.add(mail, 1, 4);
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
                base.getValue(), formats(add.getText()), formats(remove.getText()));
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
        var selected = files.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        run("Datei wird geöffnet …", () -> {
            var path = archive.documentPath(selected);
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                throw new IOException("Auf diesem System ist kein externes Öffnen verfügbar.");
            }
            Desktop.getDesktop().open(path.toFile());
            return null;
        }, unused -> {});
    }

    private <T> void run(String message, Callable<T> operation, Consumer<T> finished) {
        busy.set(true);
        status.setText(message);
        var task = new Task<T>() {
            @Override protected T call() throws Exception {
                return operation.call();
            }
        };
        task.setOnSucceeded(event -> {
            busy.set(false);
            finished.accept(task.getValue());
            filter();
        });
        task.setOnFailed(event -> {
            busy.set(false);
            filter();
            error("Aktion fehlgeschlagen", task.getException().getMessage());
        });
        Thread.ofVirtual().name("archiver-io").start(task);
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

    private MenuItem writableItem(String label, Runnable action, boolean needsEntry) {
        var item = item(label, action);
        var disabled = busy.or(canWrite.not());
        if (needsEntry) {
            disabled = disabled.or(files.getSelectionModel().selectedItemProperty().isNull());
        }
        item.disableProperty().bind(disabled);
        return item;
    }

    private static TableColumn<Entry, String> column(String title, java.util.function.Function<Entry, String> value,
                                                     double width) {
        var column = new TableColumn<Entry, String>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }

    private static Set<String> formats(String text) {
        return Arrays.stream(text.split("[,\\s]+")).filter(value -> !value.isBlank())
                .collect(Collectors.toSet());
    }
}
