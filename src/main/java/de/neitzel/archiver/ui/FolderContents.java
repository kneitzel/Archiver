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
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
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
    }

    private final DataGrid<String, Row> grid = new DataGrid<>();
    private final javafx.collections.ObservableList<Row> rows = FXCollections.observableArrayList();
    private final TextField search = new TextField();
    private final TextField tags = new TextField();
    private final CheckBox entire = new CheckBox("Gesamtes Archiv");
    private final CheckBox onlyDisallowed = new CheckBox("Nur unzulässige Formate");
    private final ToolBarPane searchBar = new ToolBarPane();
    private final ChoiceBox<View> view = new ChoiceBox<>();
    private final SimpleBooleanProperty searching = new SimpleBooleanProperty();
    private final PauseTransition delay = new PauseTransition(Duration.millis(220));
    private final Consumer<Entry> open;
    private final BiConsumer<FolderContents, Folder> navigate;
    private final Runnable statusChanged;
    private LocalArchive archive;
    private Snapshot snapshot;
    private Set<String> hidden = Set.of();
    private Map<String, SearchResult> results = Map.of();
    private String folder = "";
    private String searched = "";
    private Task<Map<String, SearchResult>> pending;
    private String searchError = "";
    private View previousView = View.FOLDERS;
    private int visibleFolders;

    FolderContents(Consumer<Entry> open, BiConsumer<FolderContents, Folder> navigate,
                   Runnable places, Runnable statusChanged) {
        this.open = open;
        this.navigate = navigate;
        this.statusChanged = statusChanged;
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
        grid.setItems(rows);
        grid.loadAsync();

        var placesButton = new Button("Zur Fundstelle …");
        placesButton.disableProperty().bind(Bindings.createBooleanBinding(() -> {
            var row = grid.selectedElementProperty().get();
            return row == null || row.entry() == null;
        }, grid.selectedElementProperty()));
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
        onlyDisallowed.selectedProperty().addListener((property, old, value) -> render());
        delay.setOnFinished(event -> searchNow());
        view.setId("folder-view");
        view.getItems().setAll(View.values());
        view.setValue(View.FOLDERS);
        view.setAccessibleText("Ansicht");
        view.disableProperty().bind(searching);
        view.valueProperty().addListener((property, old, value) -> render());

        var group = new ChoiceBox<String>();
        group.getItems().setAll("Keine Gruppierung", "Nach Ordner", "Nach Dateityp");
        group.getSelectionModel().selectFirst();
        group.setAccessibleText("Gruppierung der aktuellen Seite");
        group.setOnAction(event -> grid.setGroupingColumns(switch (group.getSelectionModel().getSelectedIndex()) {
            case 1 -> List.of("folder");
            case 2 -> List.of("type");
            default -> List.of();
        }));
        var viewBar = new ToolBar(new Label("Ansicht"), view, group, onlyDisallowed);
        viewBar.setId("view-toolbar");
        search.setPrefColumnCount(19);
        tags.setPrefColumnCount(14);
        searchBar.setId("search-toolbar");
        searchBar.setDismissible(true);
        searchBar.setDismissText("Suchleiste schließen");
        searchBar.setOnDismiss(event -> closeFind());
        searchBar.getItems().addAll(search, tags, entire, placesButton);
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
    }

    private void searchFiltersChanged() {
        updateSearchMode();
        render();
    }

    private void updateSearchMode() {
        boolean active = !search.getText().isBlank() || !ImportDialog.splitTags(tags.getText()).isEmpty()
                || entire.isSelected();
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
        render();
    }

    void update(LocalArchive source, Snapshot snapshot, Set<String> hidden) {
        this.archive = source;
        this.snapshot = snapshot;
        this.hidden = hidden;
        requestSearch();
    }

    ReadOnlyObjectProperty<Row> selection() {
        return grid.selectedElementProperty();
    }

    SearchResult result(Entry entry) {
        return search.getText().strip().equals(searched) ? results.get(entry.id()) : null;
    }

    String resultSummary() {
        int visibleFiles = rows.size() - visibleFolders;
        return (view.getValue() == View.FOLDERS ? visibleFolders + " Ordner · " : "")
                + visibleFiles + " Dateien";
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
        var task = new Task<Map<String, SearchResult>>() {
            @Override protected Map<String, SearchResult> call() throws Exception {
                return source.search(query);
            }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            if (pending != task) return;
            pending = null;
            searched = query;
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
        if (!search.getText().strip().equals(searched)) {
            visibleFolders = 0;
            rows.clear();
            statusChanged.run();
            return;
        }
        boolean recursive = view.getValue() == View.RECURSIVE;
        String prefix = entire.isSelected() ? "" : folder;
        var requested = ImportDialog.splitTags(tags.getText());
        var visible = new ArrayList<Row>();
        if (!recursive) {
            snapshot.folders().stream().filter(directory -> prefix.equals(directory.parent()))
                    .sorted(Comparator.comparing(Folder::name, String.CASE_INSENSITIVE_ORDER))
                    .map(this::describeFolder).forEach(visible::add);
        }
        visibleFolders = visible.size();
        snapshot.entries().stream()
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
        return new Row(entry, null, recursive ? entry.path() : entry.name(), entry.folder().isEmpty() ? "/" : entry.folder(),
                entry.extension().isEmpty() ? "Ohne Endung" : entry.extension(), String.join(", ", entry.tags()),
                entry.searchStatus(), entry.firstSeen() == null ? "" : DATE.format(entry.firstSeen()),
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
        return new ResultRow(content, fields, () -> {});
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
        cancelSearch();
        grid.close();
    }
}
