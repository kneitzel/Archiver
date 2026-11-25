package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.document.DocumentMetadata;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.core.LocalArchive.Snapshot;
import de.neitzel.archiver.core.SearchResult;
import de.neitzel.archiver.ui.FolderTab.Grouping;
import de.neitzel.archiver.ui.FolderTab.View;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.fx.view.DataGridColumn;
import de.neitzel.fx.view.DataGridSelection;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ResultRow;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.grid.GridCoordinator;
import de.neitzel.injection.ApplicationContext;
import jakarta.inject.Singleton;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.beans.Observable;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import lombok.Getter;

/** One folder document with independent filters, grouping and selection. */
public final class FolderContents extends VBox implements FolderTab.Owner, AutoCloseable {
    interface RowActions {
        void open(FolderContents owner, Row row, boolean newTab);
        void external(Row row);
        void move(List<Row> rows);
        void delete(List<Row> rows);
        boolean busy();
        default boolean editsBlocked() { return busy(); }
        default List<Observable> availabilityDependencies() { return List.of(); }
        default void slideshow(Row row) { }
    }
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    public record Row(Entry entry, Folder directory, String path, String folder, String type, String tags,
                      String status, String seen, String rule, String snippet) {
        private DocumentMetadata.Mail mail() { return entry == null ? null : entry.metadata().mail(); }
        private DocumentMetadata.Book book() { return entry == null ? null : entry.metadata().book(); }

        public String mailSubject() { return entry == null ? "" : entry.subject(); }
        public String mailFrom() { return mail() == null ? "" : mail().sender(); }
        public String mailTo() { return mail() == null ? "" : mail().recipient(); }
        public String mailCc() { return mail() == null ? "" : mail().cc(); }
        public Long mailSent() { return mail() == null ? null : mail().sentEpochSecond(); }
        public String bookTitle() { return book() == null ? "" : book().title(); }
        public String bookAuthors() { return book() == null ? "" : book().authors(); }
        public String bookPublisher() { return book() == null ? "" : book().publisher(); }
        public String bookLanguage() { return book() == null ? "" : book().language(); }

        public String key() {
            return directory != null ? "folder:" + directory.path() : "file:" + entry.id();
        }
        String archivePath() { return directory != null ? directory.path() : entry.path(); }
    }

    private static final ApplicationContext CONTROLLERS = new ApplicationContext(FolderTab.class);

    private final ViewModelContext models = new ViewModelContext();
    private FolderTab tab;
    private FolderTab.State state;
    private DataGrid<String, Row> grid;
    private DataGridSelection<String, Row> selectedRows;
    private final ReadOnlyObjectWrapper<Row> singleSelection = new ReadOnlyObjectWrapper<>();
    private final javafx.collections.ObservableList<Row> rows = FXCollections.observableArrayList();
    private final PauseTransition delay = new PauseTransition(Duration.millis(220));
    private final Consumer<Entry> open;
    private final BiConsumer<FolderContents, Folder> navigate;
    private final Runnable places;
    private final Runnable statusChanged;
    private final RowActions actions;
    private final BooleanBinding canBrowse;
    private final ChangeListener<GridCoordinator.State<String, Row>> gridChanged =
            (property, previous, current) -> syncGroup();
    private final ChangeListener<Number> groupingChanged = (property, previous, current) -> syncGroup();
    private FolderViewControls viewControls;
    private RowMenu currentMenu;
    private final ObjectProperty<Snapshot> snapshot = new SimpleObjectProperty<>();
    private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
    private LocalArchive archive;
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
        this(open, navigate, places, statusChanged, actions, true);
    }

    // A managed loader can supply the same FolderTab itself and connect it after FXML binding.
    static FolderContents managed(Runnable places, Runnable statusChanged, RowActions actions) {
        return new FolderContents(null, null, places, statusChanged, java.util.Objects.requireNonNull(actions), false);
    }

    private FolderContents(Consumer<Entry> open, BiConsumer<FolderContents, Folder> navigate,
                           Runnable places, Runnable statusChanged, RowActions actions, boolean loadView) {
        this.open = open;
        this.navigate = navigate;
        this.places = places;
        this.statusChanged = statusChanged;
        this.actions = actions;
        canBrowse = availability(() -> actions != null && !actions.busy());
        getStyleClass().add("archive-folder-contents");
        if (loadView) {
            var loaded = ViewLoader.load(FolderTab.class.getResource("FolderTab.fxml"), input(), CONTROLLERS, models);
            getChildren().setAll(loaded.getRoot());
            VBox.setVgrow(loaded.getRoot(), Priority.ALWAYS);
            connect();
        }
    }

    FolderTab.Input input() { return new FolderTab.Input(this, partial); }

    FolderTab connect() {
        for (var column : grid.getColumns()) validateAttribute(column);
        grid.setRowFactory(this::row);
        selectedRows = grid.observeSelection();
        singleSelection.bind(selectedRows.selectionProperty().map(current -> {
            if (current.selectedKeys().size() != 1 || current.selectedElements().size() != 1) return null;
            var row = current.selectedElements().getFirst();
            return LocalArchive.isDeleted(row.entry()) ? null : row;
        }));
        selectedRows.selectionProperty().addListener((property, previous, current) -> statusChanged.run());
        grid.loadAsync();
        grid.getColumns().stream().filter(column -> FolderLayout.METADATA_COLUMNS.contains(FolderLayout.attribute(column)))
                .forEach(column -> grid.setColumnVisible(column.getId(), false));

        state.searchTextProperty().addListener((property, old, value) -> {
            updateSearchMode();
            requestSearch();
        });
        state.tagsProperty().addListener((property, old, value) -> searchFiltersChanged());
        state.entireArchiveProperty().addListener((property, old, value) -> searchFiltersChanged());
        state.includeDeletedProperty().addListener((property, old, value) -> {
            updateSearchMode();
            requestSearch();
        });
        state.onlyDisallowedProperty().addListener((property, old, value) -> render());
        delay.setOnFinished(event -> searchNow());
        state.viewProperty().addListener((property, old, value) -> render());
        state.groupingProperty().addListener((property, old, grouping) -> {
            if (grouping != null && !grouping.columns.equals(grid.groupingColumns())) {
                grid.setGroupingColumns(grouping.columns);
            }
        });
        grid.stateProperty().addListener(gridChanged);
        grid.committedRevisionProperty().addListener(groupingChanged);
        syncGroup();
        return tab;
    }

    @Override
    public javafx.collections.ObservableList<Row> rows() { return rows; }

    @Override
    public void attach(FolderTab form, FolderTab.State state) {
        tab = form;
        this.state = state;
        grid = form.grid;
    }

    BooleanBinding configureViews(FolderViewSettings settings, Consumer<Throwable> failure) {
        viewControls = new FolderViewControls(grid, settings, tab.profiles, failure);
        state.setProfileControls(viewControls);
        return viewControls.readyProperty();
    }

    private void syncGroup() {
        state.groupingProperty().set(Grouping.of(grid.groupingColumns()));
    }

    @Override
    public void showPlaces() {
        places.run();
    }

    private void showFolderView() {
        if (viewControls == null || archive == null) return;
        var mailRoot = snapshot.get().mailAccountRoots().stream()
                .filter(root -> folder.equals(root) || folder.startsWith(root + "/"))
                .max(java.util.Comparator.comparingInt(String::length)).orElse(null);
        viewControls.show(archive, folder, mailRoot);
    }

    void showFind() {
        state.findVisibleProperty().set(true);
        var search = tab.search;
        applyCss();
        layout();
        search.requestFocus();
        search.selectAll();
        if (!search.isFocused()) {
            javafx.application.Platform.runLater(() -> {
                if (!closed && state.findVisibleProperty().get() && search.getScene() != null) search.requestFocus();
            });
        }
    }

    @Override
    public void closeFind() {
        state.findVisibleProperty().set(false);
        state.searchTextProperty().set("");
        state.tagsProperty().set("");
        state.entireArchiveProperty().set(false);
        state.includeDeletedProperty().set(false);
    }

    private void searchFiltersChanged() {
        updateSearchMode();
        render();
    }

    private void updateSearchMode() {
        boolean active = !state.searchTextProperty().get().isBlank() || !ImportDialog.splitTags(state.tagsProperty().get()).isEmpty()
                || state.entireArchiveProperty().get() || state.includeDeletedProperty().get();
        if (active == state.searching().get()) return;
        state.searching().set(active);
        if (active) {
            previousView = state.viewProperty().get();
            state.viewProperty().set(View.RECURSIVE);
        } else {
            state.viewProperty().set(previousView);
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
        if (closed) return;
        if (this.archive != source) clearSelection();
        this.archive = source;
        this.snapshot.set(snapshot);
        writable.set(source != null && !source.isReadOnly());
        this.hidden = hidden;
        while (!folder.isEmpty() && !hasFolder(folder)) {
            int slash = folder.lastIndexOf('/');
            folder = slash < 0 ? "" : folder.substring(0, slash);
        }
        showFolderView();
        requestSearch();
    }

    private boolean hasFolder(String path) { return snapshot.get().folders().stream().anyMatch(f -> f.path().equals(path)); }

    String folderPath() { return folder; }

    void relocated(List<String> paths, String target) {
        paths.stream().filter(path -> folder.equals(path) || folder.startsWith(path + "/"))
                .min(Comparator.comparingInt(String::length)).ifPresent(path -> {
                    String name = path.substring(path.lastIndexOf('/') + 1);
                    folder = (target.isEmpty() ? "" : target + "/") + name + folder.substring(path.length());
                    showFolderView();
                });
    }

    void clearSelection() {
        if (!closed) selectedRows.select(null);
    }

    /** Explicit reload after a completed archive edit, independent of list-change delivery. */
    void reload() {
        if (!closed) grid.refresh();
    }

    ContextMenu contextMenu(Row row) {
        return contextMenu(row, rowCommand(() -> actions.open(this, row, false)));
    }

    private ContextMenu contextMenu(Row row, Command open) {
        closeMenu();
        var page = grid.stateProperty().get().result();
        if (page != null && !selectedRows.getSelection().selectedElements().contains(row)) {
            page.rows().stream().filter(item -> item.model().equals(row)).findFirst()
                    .ifPresent(item -> selectedRows.select(item.key()));
        }

        var target = new MenuTarget(this, row, open);
        var menu = new RowMenu("FolderRowMenu.fxml", target, CONTROLLERS);
        currentMenu = menu;
        menu.popup.setOnHidden(event -> releaseMenu(menu.popup));
        return menu.popup;
    }

    public record MenuTarget(FolderContents folder, Row row, Command open) {}

    @Singleton
    @ViewModelClass(MenuCommands.class)
    public static final class MenuController implements HasViewModel {
        @FXML private ContextMenu menu;
        @FXML private MenuItem slideshow;

        @Override public void setViewModel(ViewModel model) {
            if (!((MenuCommands) model).supportsSlideshow) menu.getItems().remove(slideshow);
        }
    }

    @Getter
    public static final class MenuCommands extends ViewModel {
        private final Command open, openNewTab, openExternal, move, delete, slideshow;
        private final boolean supportsSlideshow;

        public MenuCommands(MenuTarget target) {
            super(target);
            var folder = target.folder();
            var row = target.row();
            var actions = folder.actions;
            var canEdit = folder.availability(folder::canEditSelection, folder.selectedRows.selectionProperty(),
                    folder.writable, folder.snapshot);
            open = target.open();
            openNewTab = new Command(folder.availability(() -> actions != null && !actions.busy()
                    && (row.entry() == null || DocumentViews.supported(row.entry().extension()))),
                    () -> actions.open(folder, row, true));
            openExternal = folder.rowCommand(() -> actions.external(row));
            move = new Command(canEdit, () -> actions.move(folder.selectedRows.getSelection().selectedElements()));
            delete = new Command(canEdit, () -> actions.delete(folder.selectedRows.getSelection().selectedElements()));
            supportsSlideshow = actions != null && (row.directory() != null || row.entry() != null
                    && !LocalArchive.isDeleted(row.entry()) && ArchiveImages.supports(row.entry().extension()));
            slideshow = new Command(folder.availability(() -> supportsSlideshow && !actions.busy()),
                    () -> actions.slideshow(row));
        }
    }

    private boolean canEditSelection() {
        var current = selectedRows.getSelection();
        var selected = current.selectedElements();
        var currentSnapshot = snapshot.get();
        return actions != null && !actions.busy() && !actions.editsBlocked() && writable.get()
                && currentSnapshot != null && !selected.isEmpty() && selected.size() == current.selectedKeys().size()
                && selected.stream().noneMatch(row -> LocalArchive.isDeleted(row.entry())
                        || !currentSnapshot.canMove(row.archivePath()));
    }

    private Command rowCommand(Runnable operation) {
        return new Command(canBrowse, operation);
    }

    private BooleanBinding availability(BooleanSupplier rule, Observable... dependencies) {
        var inputs = new ArrayList<>(List.of(dependencies));
        if (actions != null) inputs.addAll(actions.availabilityDependencies());
        return Bindings.createBooleanBinding(rule::getAsBoolean, inputs.toArray(Observable[]::new));
    }

    private void releaseMenu(ContextMenu popup) {
        if (currentMenu != null && currentMenu.popup == popup) closeMenu();
    }

    private void closeMenu() {
        if (currentMenu != null) {
            currentMenu.close();
            currentMenu = null;
        }
    }

    @Override
    public ReadOnlyObjectProperty<Row> selection() {
        return singleSelection.getReadOnlyProperty();
    }

    SearchResult result(Entry entry) {
        return state.searchTextProperty().get().strip().equals(searched) ? results.get(entry.id()) : null;
    }

    String resultSummary() {
        int visibleFiles = rows.size() - visibleFolders;
        return (partial.get() || state.viewProperty().get() == View.FOLDERS ? visibleFolders + " Ordner · " : "")
                + visibleFiles + " Dateien · " + selectedRows.getSelection().selectedKeys().size() + " ausgewählt";
    }

    String searchError() {
        return searchError;
    }

    private void requestSearch() {
        cancelSearch();
        String query = state.searchTextProperty().get().strip();
        searchError = "";
        if (archive == null || query.isEmpty()) {
            searched = "";
            searchedIncludesDeleted = state.includeDeletedProperty().get();
            results = Map.of();
            render();
        } else {
            render();
            delay.playFromStart();
        }
    }

    @Override
    public void searchNow() {
        if (closed) return;
        cancelSearch();
        String query = state.searchTextProperty().get().strip();
        if (archive == null || query.isEmpty()) return;
        var source = archive;
        boolean deleted = state.includeDeletedProperty().get();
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
        var snapshot = this.snapshot.get();
        if (snapshot == null) return;
        if (!state.searchTextProperty().get().strip().equals(searched)
                || !searched.isEmpty() && searchedIncludesDeleted != state.includeDeletedProperty().get()) {
            clearSelection();
            visibleFolders = 0;
            rows.clear();
            statusChanged.run();
            return;
        }
        boolean recursive = !partial.get() && state.viewProperty().get() == View.RECURSIVE;
        String prefix = state.entireArchiveProperty().get() ? "" : folder;
        var requested = ImportDialog.splitTags(state.tagsProperty().get());
        var visible = new ArrayList<Row>();
        if (!recursive) {
            snapshot.folders().stream().filter(directory -> prefix.equals(directory.parent()))
                    .sorted(Comparator.comparing(Folder::name, String.CASE_INSENSITIVE_ORDER))
                    .map(this::describeFolder).forEach(visible::add);
        }
        visibleFolders = visible.size();
        java.util.stream.Stream.concat(snapshot.entries().stream(), state.includeDeletedProperty().get()
                        ? snapshot.deletedEntries().stream() : java.util.stream.Stream.empty())
                .filter(entry -> entry.folder().equals(prefix)
                        || recursive && (prefix.isEmpty() || entry.folder().startsWith(prefix + "/")))
                .filter(entry -> !hidden.contains(entry.id()))
                .filter(entry -> !state.onlyDisallowedProperty().get() || !entry.allowed())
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

    private static void validateAttribute(DataGridColumn column) {
        var attribute = FolderLayout.attribute(column);
        Class<?> type;
        try {
            var getter = Row.class.getMethod(attribute);
            if (getter.getDeclaringClass() != Row.class) throw new NoSuchMethodException(attribute);
            type = getter.getReturnType();
        } catch (NoSuchMethodException absent) {
            throw new IllegalArgumentException("Spalte " + column.getId() + ": unbekanntes Zeilenattribut " + attribute);
        }
        boolean compatible = switch (column.getKind()) {
            case TEXT -> true;
            case INTEGER, DECIMAL -> Number.class.isAssignableFrom(type);
            case BOOLEAN -> type == Boolean.class || type == boolean.class;
        };
        if (!compatible) throw new IllegalArgumentException("Spalte " + column.getId() + ": Attribut " + attribute
                + " (" + type.getSimpleName() + ") passt nicht zu " + column.getKind());
    }

    private ResultRow row(Row row) {
        var fields = new LinkedHashMap<String, Region>();
        for (var column : grid.getColumns()) {
            Object value = column.getValue(row);
            String text = value == null ? "" : FolderLayout.attribute(column).equals("mailSent")
                    ? DATE.format(java.time.Instant.ofEpochSecond((Long) value)) : value.toString();
            var label = new Label(text);
            if (row.directory() != null && FolderLayout.attribute(column).equals("path")) {
                label.setStyle("-fx-font-weight: bold;");
            }
            label.setMaxWidth(Double.MAX_VALUE);
            if (!label.getText().isEmpty()) label.setTooltip(new Tooltip(label.getText()));
            fields.put(column.getId(), label);
        }
        var content = new HBox();
        var open = actions == null
                ? new Command(availability(() -> !closed), () -> activate(row))
                : rowCommand(() -> actions.open(this, row, false));
        content.getChildren().setAll(fields.values());
        content.setFocusTraversable(true);
        content.setOnMousePressed(event -> {
            if (event.getButton() == MouseButton.PRIMARY) content.requestFocus();
        });
        content.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) open.execute();
        });
        content.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) {
                open.execute();
                event.consume();
            }
        });
        var context = new ContextMenu[1];
        content.setOnContextMenuRequested(event -> {
            context[0] = contextMenu(row, actions == null ? rowCommand(() -> {}) : open);
            context[0].show(content, event.getScreenX(), event.getScreenY());
            event.consume();
        });
        return new ResultRow(content, fields, () -> {
            releaseMenu(context[0]);
            content.setOnContextMenuRequested(null);
            content.setOnMousePressed(null);
            content.setOnMouseClicked(null);
            content.setOnKeyPressed(null);
        });
    }

    private void activate(Row row) {
        if (row.directory() != null) navigate.accept(this, row.directory());
        else open.accept(row.entry());
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        cancelSearch();
        closeMenu();
        if (viewControls != null) {
            state.setProfileControls(null);
            viewControls.close();
        }
        if (grid != null) {
            grid.stateProperty().removeListener(gridChanged);
            grid.committedRevisionProperty().removeListener(groupingChanged);
        }
        singleSelection.unbind();
        if (selectedRows != null) selectedRows.close();
        models.close();
        if (grid != null) grid.close();
    }
}
