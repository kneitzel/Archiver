package de.neitzel.archiver.ui;
import javafx.application.Platform;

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
import javafx.scene.Cursor;
import javafx.scene.Node;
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
    /** Host callbacks serving a selected folder row. */
    interface RowActions {
        /**
         * Opens the targeted folder row in the requested tab.
         *
         * @param owner folder view whose selection triggered the action
         * @param row row selected for display or persistence
         * @param newTab whether to create a separate tab for this view
         */
        void open(FolderContents owner, Row row, boolean newTab);
        /**
         * Opens the targeted entry using its external application.
         *
         * @param row row selected for display or persistence
         */
        void external(Row row);
        /**
         * Shows the tag editor for the clicked file in a writable catalog.
         *
         * @param entry file identified by the clicked row
         * @param cell visible cell used to position the editor
         */
        default void editTags(Entry entry, Node cell) {}

        /** Checks for identity-changing work conflicting with the current scan.
         * @return true while relocation must wait
         */
        default boolean relocationBlocked() { return false; }
        /**
         * Moves the selected folder rows to a destination chosen by the user.
         *
         * @param rows rows in the order supplied by the caller
         */
        void move(List<Row> rows);
        /**
         * Requests deletion for all selected rows.
         *
         * @param rows rows in the order supplied by the caller
         */
        void delete(List<Row> rows);
        /**
         * Indicates whether a running archive operation blocks row actions.
         *
         * @return true when a running archive operation blocks row actions
         */
        boolean busy();
        /**
         * Checks whether the current busy or read-only state prevents modification.
         *
         * @return true when the current busy or read-only state prevents modification
         */
        default boolean editsBlocked() { return busy(); }
        /**
         * Lists the observable inputs that control row-action availability.
         *
         * @return ordered results
         */
        default List<Observable> availabilityDependencies() { return List.of(); }
        /**
         * Handles slideshow requests for hosts that support gallery playback.
         *
         * @param row row selected for display or persistence
         */
        default void slideshow(Row row) { }
    }
    /** Formatter for date in the archive interface. */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    /**
     * Display projection of an archive file or folder, including metadata, search snippet and policy state.
     *
     * @param entry archive entry to inspect or modify
     * @param directory filesystem directory on which the operation acts
     * @param path location of the file or archive entry
     * @param folder folder within the current archive or mailbox scope
     * @param type type name or format discriminator
     * @param tags labels associated with the document
     * @param status processing outcome shown to the caller or view
     * @param seen objects encountered during traversal
     * @param rule folder or filename rule being evaluated
     * @param snippet excerpt surrounding the search match
     */
    public record Row(Entry entry, Folder directory, String path, String folder, String type, String tags,
                      String status, String seen, String rule, String snippet) {
        /**
         * Retrieves mail-specific row metadata when the row represents a mail entry.
         *
         * @return mail metadata for the represented document, or null when unavailable
         */
        private DocumentMetadata.Mail mail() { return entry == null ? null : entry.metadata().mail(); }
        /**
         * Retrieves book-specific row metadata when the row represents an indexed book.
         *
         * @return bibliographic metadata extracted from the publication
         */
        private DocumentMetadata.Book book() { return entry == null ? null : entry.metadata().book(); }

        /**
         * Reads the archived mail subject for the grid row.
         *
         * @return the archived mail subject for the grid row
         */
        public String mailSubject() { return entry == null ? "" : entry.subject(); }
        /**
         * Reads the archived sender for the grid row.
         *
         * @return the archived sender for the grid row
         */
        public String mailFrom() { return mail() == null ? "" : mail().sender(); }
        /**
         * Reads the archived recipient for the grid row.
         *
         * @return the archived recipient for the grid row
         */
        public String mailTo() { return mail() == null ? "" : mail().recipient(); }
        /**
         * Reads the carbon-copy recipients for the grid row.
         *
         * @return the carbon-copy recipients for the grid row
         */
        public String mailCc() { return mail() == null ? "" : mail().cc(); }
        /**
         * Reads the sent time used to display or order the mail row.
         *
         * @return message send time in epoch seconds, or null when unavailable
         */
        public Long mailSent() { return mail() == null ? null : mail().sentEpochSecond(); }
        /**
         * Reads title metadata used by the book column.
         *
         * @return title metadata used by the book column
         */
        public String bookTitle() { return book() == null ? "" : book().title(); }
        /**
         * Reads author metadata used by the book column.
         *
         * @return author metadata used by the book column
         */
        public String bookAuthors() { return book() == null ? "" : book().authors(); }
        /**
         * Reads publisher metadata used by the book column.
         *
         * @return publisher metadata used by the book column
         */
        public String bookPublisher() { return book() == null ? "" : book().publisher(); }
        /**
         * Reads document language used by the book column.
         *
         * @return document language used by the book column
         */
        public String bookLanguage() { return book() == null ? "" : book().language(); }

        /**
         * Builds a stable row key with separate file and folder namespaces.
         *
         * @return stable lookup key used by the archive
         */
        public String key() {
            return directory != null ? "folder:" + directory.path() : "file:" + entry.id();
        }
        /**
         * Returns the archive-relative path represented by this file or folder row.
         *
         * @return the archive-relative path represented by this file or folder row
         */
        String archivePath() { return directory != null ? directory.path() : entry.path(); }
    }

    /** Controllers used by folder contents. */
    private static final ApplicationContext CONTROLLERS = ArchiveViews.controllers();

    /** Context that resolves and owns the view models for this component. */
    private final ViewModelContext models = new ViewModelContext();
    /** Target tab in the docking workspace. */
    private FolderTab tab;
    /** State captured for subsequent processing. */
    private FolderTab.State state;
    /** DataGrid displaying the current archive result set. */
    private DataGrid<String, Row> grid;
    /** Current ordered selection used for multi-row actions. */
    private DataGridSelection<String, Row> selectedRows;
    /** Observable single selection used by folder contents. */
    private final ReadOnlyObjectWrapper<Row> singleSelection = new ReadOnlyObjectWrapper<>();
    /** Rows in the order supplied by the caller. */
    private final javafx.collections.ObservableList<Row> rows = FXCollections.observableArrayList();
    /** Delay that coalesces changes to the pending search. */
    private final PauseTransition delay = new PauseTransition(Duration.millis(220));
    /** Callback for opening the selected item. */
    private final Consumer<Entry> open;
    /** Callback that opens another folder or reader location. */
    private final BiConsumer<FolderContents, Folder> navigate;
    /** Document locations for search matches. */
    private final Runnable places;
    /** Callback that propagates updated result counts to the host. */
    private final Runnable statusChanged;
    /** Host callbacks invoked by commands bound to this view. */
    private final RowActions actions;
    /** Observable can browse used by folder contents. */
    private final BooleanBinding canBrowse;
    /** Listener that propagates changes in the displayed DataGrid state. */
    private final ChangeListener<GridCoordinator.State<String, Row>> gridChanged =
            (property, previous, current) -> syncGroup();
    /** Listener that updates grouping after the saved layout changes. */
    private final ChangeListener<Number> groupingChanged = (property, previous, current) -> syncGroup();
    /** Controller for saving and restoring folder presentation profiles. */
    private FolderViewControls viewControls;
    /** Transient menu whose bindings must be released before replacing it. */
    private RowMenu currentMenu;
    /** Observable snapshot used by folder contents. */
    private final ObjectProperty<Snapshot> snapshot = new SimpleObjectProperty<>();
    /** Whether the active archive permits persistent changes. */
    private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
    /** Archive session or root being accessed. */
    private LocalArchive archive;
    /** Visibility selection or matching expression. */
    private Set<String> hidden = Set.of();
    /** Current set of completed matches or operation results. */
    private Map<String, SearchResult> results = Map.of();
    /** Folder within the current archive or mailbox scope. */
    private String folder = "";
    /** Query text associated with the latest completed result. */
    private String searched = "";
    /** Whether searched includes deleted applies to the current folder contents. */
    private boolean searchedIncludesDeleted;
    /** Current work or input awaiting completion. */
    private Task<Map<String, SearchResult>> pending;
    /** Failure to display for the active folder search. */
    private String searchError = "";
    /** Previous folder presentation retained for restoring settings during navigation. */
    private View previousView = View.FOLDERS;
    /** Count of folders included in the displayed result. */
    private int visibleFolders;
    /** Whether closed applies to the current folder contents. */
    private boolean closed;
    /** Observable partial used by folder contents. */
    private final SimpleBooleanProperty partial = new SimpleBooleanProperty();
    /** True when committed passages are still incomplete. */
    private boolean indexing;
    /** Shared lookups for the current inventory. */
    private CatalogView catalog;
    /** Generation of the most recent grid projection. */
    private long renderVersion;

    /**
     * Initializes the folder contents with the supplied open.
     *
     * @param open callback for opening the selected item
     * @param navigate callback that opens another folder or reader location
     * @param places document locations for search matches
     * @param statusChanged callback notifying the host that the folder result summary changed
     */
    FolderContents(Consumer<Entry> open, BiConsumer<FolderContents, Folder> navigate,
                   Runnable places, Runnable statusChanged) {
        this(open, navigate, places, statusChanged, null);
    }

    /**
     * Initializes the folder contents with the supplied open.
     *
     * @param open callback for opening the selected item
     * @param navigate callback that opens another folder or reader location
     * @param places document locations for search matches
     * @param statusChanged callback notifying the host that the folder result summary changed
     * @param actions callbacks invoked for the available user commands
     */
    FolderContents(Consumer<Entry> open, BiConsumer<FolderContents, Folder> navigate,
                   Runnable places, Runnable statusChanged, RowActions actions) {
        this(open, navigate, places, statusChanged, actions, true);
    }

    // A managed loader can supply the same FolderTab itself and connect it after FXML binding.
    /**
     * Creates folder contents whose navigation and actions are owned by the host.
     *
     * @param places document locations for search matches
     * @param statusChanged callback notifying the host that the folder result summary changed
     * @param actions callbacks invoked for the available user commands
     * @return folder view bound to its host actions
     */
    static FolderContents managed(Runnable places, Runnable statusChanged, RowActions actions) {
        return new FolderContents(null, null, places, statusChanged, java.util.Objects.requireNonNull(actions), false);
    }

    /**
     * Initializes the folder contents with the supplied open.
     *
     * @param open callback for opening the selected item
     * @param navigate callback that opens another folder or reader location
     * @param places document locations for search matches
     * @param statusChanged callback notifying the host that the folder result summary changed
     * @param actions callbacks invoked for the available user commands
     * @param loadView whether to construct the FXML view during initialization
     */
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
            var loaded = ViewLoader.loadWithDependencies(FolderTab.class.getResource("FolderTab.fxml"), input(), ArchiveViews.dependencies(CONTROLLERS), models);
            getChildren().setAll(loaded.getRoot());
            VBox.setVgrow(loaded.getRoot(), Priority.ALWAYS);
            connect();
        }
    }

    /**
     * Packages the folder owner and partial-scan state for FXML binding.
     *
     * @return folder-tab model carrying the owner and partial-inventory flag
     */
    FolderTab.Input input() { return new FolderTab.Input(this, partial); }

    /**
     * Attaches the live grid bindings and returns the bound folder-tab form.
     *
     * @return folder-tab view connected to this grid and its model
     */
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

    /** {@inheritDoc} */
    @Override
    public javafx.collections.ObservableList<Row> rows() { return rows; }

    /** {@inheritDoc} */
    @Override
    public void attach(FolderTab form, FolderTab.State state) {
        tab = form;
        this.state = state;
        grid = form.grid;
    }

    /**
     * Connects the folder controls to their row and search models.
     *
     * @param settings configuration values used for the operation
     * @param failure error to report or callback receiving a failure
     * @return condition reevaluated when its dependencies change
     */
    BooleanBinding configureViews(FolderViewSettings settings, Consumer<Throwable> failure) {
        viewControls = new FolderViewControls(grid, settings, tab.profiles, failure);
        state.setProfileControls(viewControls);
        return viewControls.readyProperty();
    }

    /** Synchronizes grid grouping with the selected display settings. */
    private void syncGroup() {
        state.groupingProperty().set(Grouping.of(grid.groupingColumns()));
    }

    /** {@inheritDoc} */
    @Override
    public void showPlaces() {
        places.run();
    }

    /** Switches the contents view back to folder browsing. */
    private void showFolderView() {
        if (viewControls == null || archive == null) return;
        var mailRoot = snapshot.get().mailAccountRoots().stream()
                .filter(root -> folder.equals(root) || folder.startsWith(root + "/"))
                .max(java.util.Comparator.comparingInt(String::length)).orElse(null);
        viewControls.show(archive, folder, mailRoot);
    }

    /**
     * Updates filename ordering without modifying the folder layout or the archive.
     *
     * @param enabled whether decimal filename counters sort by value
     */
    void setNumericFileNames(boolean enabled) {
        tab.setNumeric(enabled);
    }

    /** Displays the folder search controls. */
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

    /** {@inheritDoc} */
    @Override
    public void closeFind() {
        state.findVisibleProperty().set(false);
        state.searchTextProperty().set("");
        state.tagsProperty().set("");
        state.entireArchiveProperty().set(false);
        state.includeDeletedProperty().set(false);
    }

    /** Refreshes the search mode after its filters change. */
    private void searchFiltersChanged() {
        updateSearchMode();
        render();
    }

    /** Updates controls and result presentation for the current search mode. */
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

    /**
     * Sets the displayed folder and renders its current listing.
     *
     * @param folder archive folder record selected for browsing
     */
    void open(Folder folder) {
        this.folder = folder.path();
        showFolderView();
        render();
    }

    /**
     * Marks the inventory as partially loaded while the scan continues.
     *
     * @param value whether to apply the requested option
     */
    void setPartial(boolean value) {
        partial.set(value);
    }

    /** Maintains filename matching until all pending passages are published.
     * @param value whether index coverage is incomplete
     */
    void setIndexing(boolean value) { indexing = value; }

    /** Updates a tab from the window projection, skipping unchanged directory contents.
     * @param source owning session
     * @param next immutable lookup data
     */
    void update(LocalArchive source, CatalogView next) {
        boolean same = catalog != null && archive == source && !state.searching().get()
                && state.viewProperty().get() == View.FOLDERS && hidden.equals(next.hidden())
                && catalog.data().folders().equals(next.data().folders())
                && catalog.folders().getOrDefault(folder, List.of()).equals(next.folders().getOrDefault(folder, List.of()));
        catalog = next;
        if (same) {
            snapshot.set(next.data());
            return;
        }
        update(source, next.data(), next.hidden());
    }

    /**
     * Replaces the folder snapshot and resets selection when switching archives.
     *
     * @param source active archive whose inventory is being displayed
     * @param snapshot current catalog and folder observations
     * @param hidden visibility selection or matching expression
     */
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

    /**
     * Tests whether the folder view currently owns an archive folder.
     *
     * @param path location of the file or archive entry
     * @return true when the folder view currently owns an archive folder
     */
    private boolean hasFolder(String path) { return snapshot.get().folders().stream().anyMatch(f -> f.path().equals(path)); }

    /**
     * Returns the archive-relative folder shown in this view.
     *
     * @return the archive-relative folder shown in this view
     */
    String folderPath() { return folder; }

    /**
     * Adjusts the displayed folder path after relocating a folder subtree.
     *
     * @param paths paths involved in the operation
     * @param target destination of the requested operation
     */
    void relocated(List<String> paths, String target) {
        paths.stream().filter(path -> folder.equals(path) || folder.startsWith(path + "/"))
                .min(Comparator.comparingInt(String::length)).ifPresent(path -> {
                    String name = path.substring(path.lastIndexOf('/') + 1);
                    folder = (target.isEmpty() ? "" : target + "/") + name + folder.substring(path.length());
                    showFolderView();
                });
    }

    /** Clears the current grid selection. */
    void clearSelection() {
        if (!closed) selectedRows.select(null);
    }

    /** Explicit reload after a completed archive edit, independent of list-change delivery. */
    void reload() {
        if (!closed) grid.refresh();
    }

    /**
     * Builds a row menu using the active page and selection to guard actions.
     *
     * @param row row selected for display or persistence
     * @return menu whose actions are bound to the targeted row
     */
    ContextMenu contextMenu(Row row) {
        return contextMenu(row, rowCommand(() -> actions.open(this, row, false)));
    }

    /**
     * Builds a row menu using the active page and selection to guard actions.
     *
     * @param row row selected for display or persistence
     * @param open callback for opening the selected item
     * @return menu whose actions are bound to the targeted row
     */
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

    /**
     * Row and folder context captured for a menu's opening command.
     *
     * @param folder view owning the targeted row
     * @param row row selected for display or persistence
     * @param open command to open the selected item
     */
    public record MenuTarget(FolderContents folder, Row row, Command open) {}

    /** Connects the context menu entries to the actions available for the selected . */
    @Singleton
    @ViewModelClass(MenuCommands.class)
    public static final class MenuController implements HasViewModel {

        /** Creates an instance of {@code MenuController}. */
        public MenuController() {}

        /** Transient menu attached to the selected trash row. */
        @FXML private ContextMenu menu;
        /** FXML menu item for slideshow in the folder contents view. */
        @FXML private MenuItem slideshow;

        /** {@inheritDoc} */
        @Override public void setViewModel(ViewModel model) {
            if (!((MenuCommands) model).supportsSlideshow) menu.getItems().remove(slideshow);
        }
    }

    /** Commands available for the row targeted by a context menu. */
    @Getter
    public static final class MenuCommands extends ViewModel {
        /** Command for the open action in folder contents. */
        private final Command open;
        /** Command for the open new tab action in folder contents. */
        private final Command openNewTab;
        /** Command for the open external action in folder contents. */
        private final Command openExternal;
        /** Command for the move action in folder contents. */
        private final Command move;
        /** Command for the delete action in folder contents. */
        private final Command delete;
        /** Command for the slideshow action in folder contents. */
        private final Command slideshow;
        /** Whether supports slideshow applies to the current folder contents. */
        private final boolean supportsSlideshow;

        /**
         * Initializes the menu commands for folder contents with the supplied target.
         *
         * @param target row and actions captured by the context-menu request
         */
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

    /**
     * Tests whether all selected rows permit the requested mutation.
     *
     * @return true when every selected row permits modification
     */
    private boolean canEditSelection() {
        var current = selectedRows.getSelection();
        var selected = current.selectedElements();
        var currentSnapshot = snapshot.get();
        return actions != null && !actions.busy() && !actions.editsBlocked() && !actions.relocationBlocked() && writable.get()
                && currentSnapshot != null && !selected.isEmpty() && selected.size() == current.selectedKeys().size()
                && selected.stream().noneMatch(row -> LocalArchive.isDeleted(row.entry())
                        || !currentSnapshot.canMove(row.archivePath()));
    }

    /**
     * Builds the command bound to a row action and its availability.
     *
     * @param operation operation to run or journal entry to recover
     * @return the command bound to this action
     */
    private Command rowCommand(Runnable operation) {
        return new Command(canBrowse, operation);
    }

    /**
     * Combines row-action dependencies into an observable availability condition.
     *
     * @param rule folder or filename rule being evaluated
     * @param dependencies observable values affecting command availability
     * @return condition reevaluated when its dependencies change
     */
    private BooleanBinding availability(BooleanSupplier rule, Observable... dependencies) {
        var inputs = new ArrayList<>(List.of(dependencies));
        if (actions != null) inputs.addAll(actions.availabilityDependencies());
        return Bindings.createBooleanBinding(rule::getAsBoolean, inputs.toArray(Observable[]::new));
    }

    /**
     * Detaches transient row-menu bindings when the menu is discarded.
     *
     * @param popup context menu currently displaying the actions
     */
    private void releaseMenu(ContextMenu popup) {
        if (currentMenu != null && currentMenu.popup == popup) closeMenu();
    }

    /** Hides the context menu and disconnects its row actions. */
    private void closeMenu() {
        if (currentMenu != null) {
            currentMenu.close();
            currentMenu = null;
        }
    }

    /** {@inheritDoc} */
    @Override
    public ReadOnlyObjectProperty<Row> selection() {
        return singleSelection.getReadOnlyProperty();
    }

    /**
     * Retrieves matches only when they belong to the current query text.
     *
     * @param entry archive entry to inspect or modify
     * @return matching excerpt and reader locations for the entry
     */
    SearchResult result(Entry entry) {
        return state.searchTextProperty().get().strip().equals(searched) ? results.get(entry.id()) : null;
    }

    /**
     * Formats the search result count and scope for the view.
     *
     * @return text formatted for the current view
     */
    String resultSummary() {
        int visibleFiles = rows.size() - visibleFolders;
        return (partial.get() || state.viewProperty().get() == View.FOLDERS ? visibleFolders + " Ordner · " : "")
                + visibleFiles + " Dateien · " + selectedRows.getSelection().selectedKeys().size() + " ausgewählt";
    }

    /**
     * Displays the failure of the current folder search.
     *
     * @return search error
     */
    String searchError() {
        return searchError;
    }

    /** Starts a search using the selected folder and filter settings. */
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

    /** {@inheritDoc} */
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
            if (partial.get()) {
                searched = query;
                searchedIncludesDeleted = deleted;
                results = Map.of();
                render();
            }
            statusChanged.run();
        });
        Thread.ofVirtual().name("archiver-search").start(task);
    }

    /** Refreshes an active query when another committed index batch becomes available. */
    void indexAdvanced() {
        if (!closed && pending == null && !state.searchTextProperty().get().isBlank()) searchNow();
    }

    /** Cancels outstanding searches when their view or query changes. */
    private void cancelSearch() {
        delay.stop();
        if (pending != null) {
            pending.cancel();
            pending = null;
        }
    }

    /** Populates the grid rows for the active folder and search mode. */
    private void render() {
        var snapshot = this.snapshot.get();
        long version = ++renderVersion;
        if (snapshot == null) return;
        if (!state.searchTextProperty().get().strip().equals(searched)
                || !searched.isEmpty() && searchedIncludesDeleted != state.includeDeletedProperty().get()) {
            clearSelection();
            visibleFolders = 0;
            rows.clear();
            statusChanged.run();
            return;
        }
        boolean recursive = state.viewProperty().get() == View.RECURSIVE;
        String prefix = state.entireArchiveProperty().get() ? "" : folder;
        int pathStart = state.searching().get() && !prefix.isEmpty() ? prefix.length() + 1 : 0;
        var requested = ImportDialog.splitTags(state.tagsProperty().get());
        var visible = new ArrayList<Row>();
        if (!recursive) {
            snapshot.folders().stream().filter(directory -> prefix.equals(directory.parent()))
                    .sorted(Comparator.comparing(Folder::name, String.CASE_INSENSITIVE_ORDER))
                    .map(this::describeFolder).forEach(visible::add);
        }
        int foldersShown = visible.size();
        var files = !recursive && catalog != null && catalog.data() == snapshot
                ? catalog.folders().getOrDefault(prefix, List.of()) : snapshot.entries();
        boolean includeDeleted = state.includeDeletedProperty().get();
        var excluded = hidden;
        var matches = results;
        var query = searched;
        boolean incomplete = partial.get() || indexing;
        boolean violations = state.onlyDisallowedProperty().get();
        Runnable project = () -> {
            java.util.stream.Stream.concat(files.stream(), includeDeleted
                            ? snapshot.deletedEntries().stream() : java.util.stream.Stream.empty())
                    .filter(entry -> entry.folder().equals(prefix)
                            || recursive && (prefix.isEmpty() || entry.folder().startsWith(prefix + "/")))
                    .filter(entry -> !excluded.contains(entry.id()))
                    .filter(entry -> !violations || !entry.allowed())
                    .filter(entry -> entry.tags().containsAll(requested))
                    .filter(entry -> query.isEmpty() || matches.containsKey(entry.id())
                            || incomplete && entry.name().toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT)))
                    .sorted(Comparator.comparing(Entry::path, String.CASE_INSENSITIVE_ORDER))
                    .map(entry -> describe(entry, recursive, pathStart, matches.get(entry.id()))).forEach(visible::add);
            Runnable publish = () -> {
                if (closed || version != renderVersion) return;
                visibleFolders = foldersShown;
                if (!rows.equals(visible)) rows.setAll(visible);
                statusChanged.run();
            };
            if (Platform.isFxApplicationThread()) publish.run();
            else Platform.runLater(publish);
        };
        if (files.size() < 500) project.run();
        else Thread.ofVirtual().name("archiver-rows").start(project);
    }

    /**
     * Formats descriptive text for the selected folder.
     *
     * @param directory filesystem directory on which the operation acts
     * @return descriptive text for the selected folder
     */
    private Row describeFolder(Folder directory) {
        String parent = directory.parent().isEmpty() ? "/" : directory.parent();
        return new Row(null, directory, directory.name(), parent, "Ordner", "", "", "", "", "");
    }

    /**
     * Converts an archive entry and its search match to a display row.
     *
     * @param entry archive entry to inspect or modify
     * @param result matching passages or null
     * @param recursive whether nested folders participate
     * @param pathStart length of the search folder prefix, including its trailing slash
     * @return row containing the resolved archive metadata
     */
    private Row describe(Entry entry, boolean recursive, int pathStart, SearchResult result) {
        String snippet = result == null || result.snippet().isBlank() ? entry.subject() : result.snippet();
        String path = recursive ? LocalArchive.originalPath(entry).substring(pathStart) : entry.name();
        return new Row(entry, null, path, entry.folder().isEmpty() ? "/" : entry.folder(),
                entry.extension().isEmpty() ? "Ohne Endung" : entry.extension(), String.join(", ", entry.tags()),
                (LocalArchive.isDeleted(entry) ? "Gelöscht · " : "") + entry.searchStatus(), entry.firstSeen() == null ? "" : DATE.format(entry.firstSeen()),
                entry.allowed() ? "Erlaubt" : "Nicht erlaubt", snippet);
    }

    /**
     * Checks whether the requested grid column attribute can be resolved.
     *
     * @param column column definition to inspect or update
     */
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

    /**
     * Creates the visible column cells for a folder row.
     *
     * @param row grid result whose cell content is being built
     * @return the visible column cells for a folder row
     */
    private ResultRow row(Row row) {
        var fields = new LinkedHashMap<String, Region>();
        for (var column : grid.getColumns()) {
            Object value = column.getValue(row);
            var attribute = FolderLayout.attribute(column);
            String text = value == null ? "" : attribute.equals("mailSent")
                    ? DATE.format(java.time.Instant.ofEpochSecond((Long) value)) : value.toString();
            var label = new Label(text);
            if (row.directory() != null && attribute.equals("path")) {
                label.setStyle("-fx-font-weight: bold;");
            }
            label.setMaxWidth(Double.MAX_VALUE);
            if (!label.getText().isEmpty()) label.setTooltip(new Tooltip(label.getText()));
            if (attribute.equals("tags") && actions != null && writable.get()
                    && row.entry() != null && !row.entry().provisional() && !LocalArchive.isDeleted(row.entry())) {
                configureTagCell(label, row.entry());
            }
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
            fields.values().forEach(field -> {
                if (field.getOnMouseClicked() != null) field.setOnMouseClicked(null);
            });
            content.setOnContextMenuRequested(null);
            content.setOnMousePressed(null);
            content.setOnMouseClicked(null);
            content.setOnKeyPressed(null);
        });
    }

    /**
     * Makes the entire tags cell clickable, including the space for a first tag.
     * Ordinary clicks still reach the grid's selection handler.
     *
     * @param cell label occupying the tags column
     * @param entry file represented by the row
     */
    private void configureTagCell(Label cell, Entry entry) {
        cell.getStyleClass().add("entry-tags");
        cell.setMaxHeight(Double.MAX_VALUE);
        cell.setPickOnBounds(true);
        cell.setCursor(Cursor.HAND);
        cell.setAccessibleHelp("Tags bearbeiten");
        if (cell.getText().isEmpty()) cell.setTooltip(new Tooltip("Tags bearbeiten"));
        cell.setOnMouseClicked(event -> {
            if (event.getButton() != MouseButton.PRIMARY || event.isShiftDown()
                    || event.isAltDown() || event.isControlDown() || event.isMetaDown()) return;
            if (event.getClickCount() > 1) {
                event.consume();
            } else if (!closed && writable.get() && !partial.get() && !actions.editsBlocked()) {
                actions.editTags(entry, cell);
            }
        });
    }

    /**
     * Navigates to a directory or invokes the action for the selected file row.
     *
     * @param row row selected for display or persistence
     */
    private void activate(Row row) {
        if (row.directory() != null) navigate.accept(this, row.directory());
        else open.accept(row.entry());
    }

    /** {@inheritDoc} */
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
