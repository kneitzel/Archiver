package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.Snapshot;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.fx.control.ToolBarPane;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.fx.view.DataGridColumn;
import de.neitzel.fx.view.ResultRow;
import de.neitzel.fx.view.RowSelectionMode;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** One folder document with independent filters, grouping and selection. */
public final class FolderContents extends VBox implements AutoCloseable {
    interface RowActions {
        void open(FolderContents owner, Row row, boolean newTab);
        void external(Row row);
        void move(List<Row> rows);
        void delete(List<Row> rows);
        boolean busy();
        default boolean editsBlocked() { return busy(); }
        default void slideshow(Row row) { }
    }
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    private enum View {
        FOLDERS("Ordner anzeigen"), RECURSIVE("Dateien rekursiv anzeigen");

        private final String label;

        View(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    public record Row(Entry entry, Folder directory, String path, String folder, String type, String tags,
                      String status, String seen, String rule, String snippet) {
        String key() {
            return directory != null ? "folder:" + directory.path() : "file:" + entry.id();
        }
        String archivePath() { return directory != null ? directory.path() : entry.path(); }
    }

    private final DataGrid<String, Row> grid = new DataGrid<>();
    private final ReadOnlyObjectWrapper<Row> singleSelection = new ReadOnlyObjectWrapper<>();
    private final javafx.collections.ObservableList<Row> rows = FXCollections.observableArrayList();
    private final TextField search = new TextField();
    private final TextField tags = new TextField();
    private final CheckBox entire = new CheckBox("Gesamtes Archiv");
    private final CheckBox includeDeleted = new CheckBox("Gelöschte Dateien einbeziehen");
    private final CheckBox onlyDisallowed = new CheckBox("Nur unzulässige Formate");
    private final ToolBarPane searchBar = new ToolBarPane();
    private final ChoiceBox<View> view = new ChoiceBox<>();
    private final SimpleBooleanProperty searching = new SimpleBooleanProperty();
    private final PauseTransition delay = new PauseTransition(Duration.millis(220));
    private final Consumer<Entry> open;
    private final BiConsumer<FolderContents, Folder> navigate;
    private final Runnable statusChanged;
    private final RowActions actions;
    private FolderViewControls viewControls;
    private final ChoiceBox<String> group = new ChoiceBox<>();
    private final ToolBar viewBar;
    private LocalArchive archive;
    private Snapshot snapshot;
    private Set<String> hidden = Set.of();
    private Map<String, SearchResult> results = Map.of();
    private String folder = "";
    private String searched = "";
    private boolean searchedIncludesDeleted;
    private Task<Map<String, SearchResult>> pending;
    private String searchError = "";
    private View previousView = View.FOLDERS;
    private int visibleFolders;
    private boolean closed;
    private final SimpleBooleanProperty partial = new SimpleBooleanProperty();

    FolderContents(Consumer<Entry> open, BiConsumer<FolderContents, Folder> navigate,
                   Runnable places, Runnable statusChanged) {
        this(open, navigate, places, statusChanged, null);
    }

    FolderContents(Consumer<Entry> open, BiConsumer<FolderContents, Folder> navigate,
                   Runnable places, Runnable statusChanged, RowActions actions) {
        this.open = open;
        this.navigate = navigate;
        this.statusChanged = statusChanged;
        this.actions = actions;
        getStyleClass().add("archive-folder-contents");
        setSpacing(10);
        setPadding(new Insets(12));
        grid.getColumns().setAll(
                column("path", "Name / Pfad", 230), column("folder", "Ordner", 145), column("type", "Dateityp", 100),
                column("tags", "Tags", 130), column("snippet", "Betreff / Textausschnitt", 245),
                column("seen", "Ersterfassung", 145), column("rule", "Formatregel", 120),
                column("status", "Volltextstatus", 150));
        grid.setKeyFactory(Row::key);
        grid.setRowFactory(this::row);
        grid.setGroupingEnabled(true);
        grid.setSelectionMode(RowSelectionMode.MULTIPLE);
        singleSelection.bind(Bindings.createObjectBinding(() ->
                grid.selectedKeysProperty().size() == 1 && grid.selectedElementsProperty().size() == 1
                        && !LocalArchive.isDeleted(grid.selectedElementsProperty().getFirst().entry())
                        ? grid.selectedElementsProperty().getFirst() : null,
                grid.selectedKeysProperty(), grid.selectedElementsProperty()));
        grid.selectedKeysProperty().addListener((javafx.beans.InvalidationListener) property -> statusChanged.run());
        grid.setSetupId("archive-folder");
        grid.setItems(rows);
        grid.loadAsync();

        var placesButton = ArchiveIcons.LOCATION.button("Zur Fundstelle …");
        placesButton.disableProperty().bind(Bindings.createBooleanBinding(() -> {
            var row = singleSelection.get();
            return row == null || row.entry() == null;
        }, singleSelection));
        placesButton.setOnAction(event -> places.run());
        search.setPromptText("Volltext oder Dateiname");
        search.setAccessibleText("Volltextsuche");
        tags.setPromptText("Tags, durch Kommas getrennt");
        tags.setAccessibleText("Tag-Filter");
        search.textProperty().addListener((property, old, value) -> {
            updateSearchMode();
            requestSearch();
        });
        search.setOnAction(event -> searchNow());
        tags.textProperty().addListener((property, old, value) -> searchFiltersChanged());
        entire.selectedProperty().addListener((property, old, value) -> searchFiltersChanged());
        includeDeleted.selectedProperty().addListener((property, old, value) -> {
            updateSearchMode();
            requestSearch();
        });
        onlyDisallowed.selectedProperty().addListener((property, old, value) -> render());
        delay.setOnFinished(event -> searchNow());
        view.setId("folder-view");
        view.getItems().setAll(View.values());
        view.setValue(View.FOLDERS);
        view.setAccessibleText("Ansicht");
        view.disableProperty().bind(searching.or(partial));
        view.valueProperty().addListener((property, old, value) -> render());

        group.getItems().setAll("Keine Gruppierung", "Nach Ordner", "Nach Dateityp");
        group.getSelectionModel().selectFirst();
        group.setAccessibleText("Gruppierung der aktuellen Seite");
        group.setOnAction(event -> {
            if (group.getSelectionModel().isEmpty()) return;
            var columns = switch (group.getSelectionModel().getSelectedIndex()) {
                case 1 -> List.of("folder");
                case 2 -> List.of("type");
                default -> List.<String>of();
            };
            if (!columns.equals(grid.groupingColumns())) grid.setGroupingColumns(columns);
        });
        grid.stateProperty().addListener((property, previous, current) -> syncGroup());
        grid.committedRevisionProperty().addListener((property, previous, current) -> syncGroup());
        viewBar = new ToolBar(new Label("Ansicht"), view, group, onlyDisallowed);
        viewBar.setId("view-toolbar");
        search.setPrefColumnCount(19);
        tags.setPrefColumnCount(14);
        searchBar.setId("search-toolbar");
        searchBar.setDismissible(true);
        searchBar.setDismissText("Suchleiste schließen");
        searchBar.setOnDismiss(event -> closeFind());
        searchBar.getItems().addAll(search, tags, entire, includeDeleted, placesButton);
        searchBar.setVisible(false);
        searchBar.managedProperty().bind(searchBar.visibleProperty());
        searchBar.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                closeFind();
                event.consume();
            }
        });
        getChildren().setAll(viewBar, searchBar, grid);
        VBox.setVgrow(grid, Priority.ALWAYS);
    }

    void configureViews(FolderViewSettings settings, Consumer<Throwable> failure) {
        viewControls = new FolderViewControls(grid, settings, viewBar, failure);
    }

    private void syncGroup() {
        var columns = grid.groupingColumns();
        if (columns.equals(List.of("folder"))) group.getSelectionModel().select(1);
        else if (columns.equals(List.of("type"))) group.getSelectionModel().select(2);
        else if (columns.isEmpty()) group.getSelectionModel().select(0);
        else group.getSelectionModel().clearSelection();
    }

    private void showFolderView() {
        if (viewControls != null && archive != null) viewControls.show(archive.getRoot(), folder);
    }

    void showFind() {
        searchBar.setVisible(true);
        applyCss();
        layout();
        search.requestFocus();
        search.selectAll();
        if (!search.isFocused()) {
            javafx.application.Platform.runLater(() -> {
                if (searchBar.isVisible() && search.getScene() != null) search.requestFocus();
            });
        }
    }

    void closeFind() {
        searchBar.setVisible(false);
        search.clear();
        tags.clear();
        entire.setSelected(false);
        includeDeleted.setSelected(false);
    }

    private void searchFiltersChanged() {
        updateSearchMode();
        render();
    }

    private void updateSearchMode() {
        boolean active = !search.getText().isBlank() || !ImportDialog.splitTags(tags.getText()).isEmpty()
                || entire.isSelected() || includeDeleted.isSelected();
        if (active == searching.get()) return;
        searching.set(active);
        if (active) {
            previousView = view.getValue();
            view.setValue(View.RECURSIVE);
        } else {
            view.setValue(previousView);
        }
    }

    void open(Folder folder) {
        this.folder = folder.path();
        showFolderView();
        render();
    }

    void setPartial(boolean value) {
        partial.set(value);
    }

    void update(LocalArchive source, Snapshot snapshot, Set<String> hidden) {
        this.archive = source;
        this.snapshot = snapshot;
        this.hidden = hidden;
        while (!folder.isEmpty() && !hasFolder(folder)) {
            int slash = folder.lastIndexOf('/');
            folder = slash < 0 ? "" : folder.substring(0, slash);
        }
        showFolderView();
        requestSearch();
    }

    private boolean hasFolder(String path) { return snapshot.folders().stream().anyMatch(f -> f.path().equals(path)); }

    String folderPath() { return folder; }

    void relocated(List<String> paths, String target) {
        paths.stream().filter(path -> folder.equals(path) || folder.startsWith(path + "/"))
                .min(Comparator.comparingInt(String::length)).ifPresent(path -> {
                    String name = path.substring(path.lastIndexOf('/') + 1);
                    folder = (target.isEmpty() ? "" : target + "/") + name + folder.substring(path.length());
                    showFolderView();
                });
    }

    void clearSelection() { grid.select(null); }

    /** Explicit reload after a completed archive edit, independent of list-change delivery. */
    void reload() {
        if (!closed) grid.refresh();
    }

    ContextMenu contextMenu(Row row) {
        if (!grid.selectedKeysProperty().contains(row.key())) grid.select(row.key());
        var selected = List.copyOf(grid.selectedElementsProperty());
        boolean unavailable = actions == null || actions.busy();
        var open = new MenuItem("Öffnen");
        var newTab = new MenuItem("Öffnen in neuem Tab");
        var external = new MenuItem("Öffnen in externer Anwendung");
        var move = new MenuItem("Verschieben …");
        var delete = new MenuItem("Löschen …");
        open.setDisable(unavailable);
        newTab.setDisable(unavailable || row.entry() != null
                && !DocumentViews.supported(row.entry().extension()));
        external.setDisable(unavailable);
        boolean writable = !unavailable && !actions.editsBlocked() && archive != null && !archive.isReadOnly()
                && !selected.isEmpty() && selected.size() == grid.selectedKeysProperty().size()
                && selected.stream().noneMatch(item -> LocalArchive.isDeleted(item.entry()));
        boolean locked = !writable || snapshot == null
                || selected.stream().anyMatch(item -> !snapshot.canMove(item.archivePath()));
        move.setDisable(locked);
        delete.setDisable(locked);
        if (actions != null) {
            open.setOnAction(event -> actions.open(this, row, false));
            newTab.setOnAction(event -> actions.open(this, row, true));
            external.setOnAction(event -> actions.external(row));
            move.setOnAction(event -> actions.move(selected));
            delete.setOnAction(event -> actions.delete(selected));
        }
        var menu = new ContextMenu(open, newTab, external, new SeparatorMenuItem(), move, delete);
        if (actions != null && (row.directory() != null || row.entry() != null
                && !LocalArchive.isDeleted(row.entry()) && ArchiveImages.supports(row.entry().extension()))) {
            var slideshow = new MenuItem("Diashow starten");
            slideshow.setDisable(unavailable);
            slideshow.setOnAction(event -> actions.slideshow(row));
            menu.getItems().add(slideshow);
        }
        return menu;
    }

    ReadOnlyObjectProperty<Row> selection() {
        return singleSelection.getReadOnlyProperty();
    }

    SearchResult result(Entry entry) {
        return search.getText().strip().equals(searched) ? results.get(entry.id()) : null;
    }

    String resultSummary() {
        int visibleFiles = rows.size() - visibleFolders;
        return (partial.get() || view.getValue() == View.FOLDERS ? visibleFolders + " Ordner · " : "")
                + visibleFiles + " Dateien · " + grid.selectedKeysProperty().size() + " ausgewählt";
    }

    String searchError() {
        return searchError;
    }

    private void requestSearch() {
        cancelSearch();
        String query = search.getText().strip();
        searchError = "";
        if (archive == null || query.isEmpty()) {
            searched = "";
            searchedIncludesDeleted = includeDeleted.isSelected();
            results = Map.of();
            render();
        } else {
            render();
            delay.playFromStart();
        }
    }

    private void searchNow() {
        cancelSearch();
        String query = search.getText().strip();
        if (archive == null || query.isEmpty()) return;
        var source = archive;
        boolean deleted = includeDeleted.isSelected();
        var task = new Task<Map<String, SearchResult>>() {
            @Override protected Map<String, SearchResult> call() throws Exception {
                return source.search(query, deleted);
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            if (pending != task) return;
            pending = null;
            searched = query;
            searchedIncludesDeleted = deleted;
            results = task.getValue();
            searchError = "";
            render();
        });
        task.setOnFailed(event -> {
            if (pending != task) return;
            pending = null;
            searchError = "Volltextsuche fehlgeschlagen · " + task.getException().getMessage();
            statusChanged.run();
        });
        Thread.ofVirtual().name("archiver-search").start(task);
    }

    private void cancelSearch() {
        delay.stop();
        if (pending != null) {
            pending.cancel();
            pending = null;
        }
    }

    private void render() {
        if (snapshot == null) return;
        if (!search.getText().strip().equals(searched)
                || !searched.isEmpty() && searchedIncludesDeleted != includeDeleted.isSelected()) {
            visibleFolders = 0;
            rows.clear();
            statusChanged.run();
            return;
        }
        boolean recursive = !partial.get() && view.getValue() == View.RECURSIVE;
        String prefix = entire.isSelected() ? "" : folder;
        var requested = ImportDialog.splitTags(tags.getText());
        var visible = new ArrayList<Row>();
        if (!recursive) {
            snapshot.folders().stream().filter(directory -> prefix.equals(directory.parent()))
                    .sorted(Comparator.comparing(Folder::name, String.CASE_INSENSITIVE_ORDER))
                    .map(this::describeFolder).forEach(visible::add);
        }
        visibleFolders = visible.size();
        java.util.stream.Stream.concat(snapshot.entries().stream(), includeDeleted.isSelected()
                        ? snapshot.deletedEntries().stream() : java.util.stream.Stream.empty())
                .filter(entry -> entry.folder().equals(prefix)
                        || recursive && (prefix.isEmpty() || entry.folder().startsWith(prefix + "/")))
                .filter(entry -> !hidden.contains(entry.id()))
                .filter(entry -> !onlyDisallowed.isSelected() || !entry.allowed())
                .filter(entry -> entry.tags().containsAll(requested))
                .filter(entry -> searched.isEmpty() || results.containsKey(entry.id()))
                .sorted(Comparator.comparing(Entry::path, String.CASE_INSENSITIVE_ORDER))
                .map(entry -> describe(entry, recursive)).forEach(visible::add);
        rows.setAll(visible);
        statusChanged.run();
    }

    private Row describeFolder(Folder directory) {
        String parent = directory.parent().isEmpty() ? "/" : directory.parent();
        return new Row(null, directory, directory.name(), parent, "Ordner", "", "", "", "", "");
    }

    private Row describe(Entry entry, boolean recursive) {
        var result = results.get(entry.id());
        String snippet = result == null || result.snippet().isBlank() ? entry.subject() : result.snippet();
        return new Row(entry, null, recursive ? LocalArchive.originalPath(entry) : entry.name(), entry.folder().isEmpty() ? "/" : entry.folder(),
                entry.extension().isEmpty() ? "Ohne Endung" : entry.extension(), String.join(", ", entry.tags()),
                (LocalArchive.isDeleted(entry) ? "Gelöscht · " : "") + entry.searchStatus(), entry.firstSeen() == null ? "" : DATE.format(entry.firstSeen()),
                entry.allowed() ? "Erlaubt" : "Nicht erlaubt", snippet);
    }

    private ResultRow row(Row row) {
        var fields = new LinkedHashMap<String, Region>();
        for (var column : grid.getColumns()) {
            var label = new Label(column.getValue(row).toString());
            if (row.directory() != null && column.getId().equals("path")) {
                label.setStyle("-fx-font-weight: bold;");
            }
            label.setMaxWidth(Double.MAX_VALUE);
            if (!label.getText().isEmpty()) label.setTooltip(new Tooltip(label.getText()));
            fields.put(column.getId(), label);
        }
        var content = new HBox();
        content.getChildren().setAll(fields.values());
        content.setFocusTraversable(true);
        content.setOnMousePressed(event -> {
            if (event.getButton() == MouseButton.PRIMARY) content.requestFocus();
        });
        content.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) activate(row);
        });
        content.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) {
                activate(row);
                event.consume();
            }
        });
        var context = new ContextMenu[1];
        content.setOnContextMenuRequested(event -> {
            if (context[0] != null) context[0].hide();
            context[0] = contextMenu(row);
            context[0].show(content, event.getScreenX(), event.getScreenY());
            event.consume();
        });
        return new ResultRow(content, fields, () -> {
            if (context[0] != null) context[0].hide();
        });
    }

    private void activate(Row row) {
        if (row.directory() != null) navigate.accept(this, row.directory());
        else open.accept(row.entry());
    }

    private static DataGridColumn column(String id, String title, double width) {
        var column = new DataGridColumn();
        column.setId(id);
        column.setHeader(title);
        column.setWidth(width);
        return column;
    }

    @Override public void close() {
        closed = true;
        if (viewControls != null) viewControls.close();
        cancelSearch();
        grid.close();
        singleSelection.unbind();
    }
}
