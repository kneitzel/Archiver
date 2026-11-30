package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.TrashItem;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.function.Function;
import javafx.beans.InvalidationListener;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import lombok.Getter;

/** Archive-local trash, with original locations and a file list for selected folders. */
final class TrashPane extends VBox implements AutoCloseable {
    /** Connects the trash pane controls to their model and actions. */
    interface Actions {
        /**
         * Opens a file retained in trash for viewing.
         *
         * @param entry archive entry to inspect or modify
         */
        void open(Entry entry);
        /**
         * Restores the selected trash entries.
         *
         * @param items selected or retained items to process
         */
        void restore(List<TrashItem> items);
        /**
         * Permanently deletes the selected trash entries.
         *
         * @param items selected or retained items to process
         */
        void delete(List<TrashItem> items);
        /** Permanently clears all retained entries. */
        void empty();
    }

    /**
     * Host busy state and callbacks used by the docked trash view.
     *
     * @param busy observable flag blocking conflicting actions while work is running
     * @param actions callbacks invoked for the available user commands
     */
    record Session(ObservableBooleanValue busy, Actions actions) {}

    /** Context that resolves and owns the view models for this component. */
    private final ViewModelContext models = new ViewModelContext();
    /** Shared observable state used by the trash table and its commands. */
    private final Presentation presentation;

    /**
     * Initializes the trash pane with the supplied busy.
     *
     * @param busy observable flag blocking conflicting actions while work is running
     * @param actions callbacks invoked for the available user commands
     */
    TrashPane(ObservableBooleanValue busy, Actions actions) {
        var context = new ApplicationContext(TrashPane.class);
        var loaded = ViewLoader.loadWithDependencies(TrashPane.class.getResource("TrashPane.fxml"), new Session(busy, actions),
                ArchiveViews.dependencies(context), models);
        presentation = (Presentation) loaded.getViewModel();
        getChildren().add(loaded.getRoot());
        setId("archive-trash");
        setVgrow(loaded.getRoot(), Priority.ALWAYS);
    }

    /**
     * Builds the context menu for the selected trash item.
     *
     * @param item entry targeted by the operation
     * @return the context menu for the selected trash item
     */
    ContextMenu itemContextMenu(TrashItem item) {
        return presentation.view.itemContextMenu(item);
    }

    /**
     * Publishes the current archive snapshot and write permissions to the trash view.
     *
     * @param snapshot current catalog and folder observations
     * @param canWrite whether the active archive allows persistent changes
     */
    void update(LocalArchive.Snapshot snapshot, boolean canWrite) {
        presentation.view.update(snapshot, canWrite);
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        models.close();
    }

    /** Holds the current archive snapshot and the actions shared by all affordances. */
    public static final class Presentation extends ViewModel {
        /** Current archive or preview session. */
        private final Session session;
        /** Whether the active archive permits persistent changes. */
        private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
        /** Observable active used by trash pane. */
        private final SimpleBooleanProperty active = new SimpleBooleanProperty(true);
        /** Text describing the retained trash files or folder currently shown. */
        private final ReadOnlyStringWrapper selectionSummary = new ReadOnlyStringWrapper();
        /** Document or message entries in the current scope. */
        private final ObservableList<TrashItem> entries = FXCollections.observableArrayList();
        /** Items targeted by the command. */
        private final ObservableList<TrashItem> selection = FXCollections.observableArrayList();
        /** Number of remote messages removed by the retention pass. */
        private final ObservableList<Entry> deleted = FXCollections.observableArrayList();
        /** Command for the delete selection action in trash pane. */
        @Getter private final Command deleteSelection;
        /** Command for the restore selection action in trash pane. */
        @Getter private final Command restoreSelection;
        /** Command for the empty trash action in trash pane. */
        @Getter private final Command emptyTrash;
        /** JavaFX content being installed or managed. */
        private Controller view;

        /**
         * Captures the presentation state with a defensive copy of the supplied collection.
         *
         * @param session current archive or preview session
         */
        Presentation(Session session) {
            super(session);
            this.session = session;
            var editable = Bindings.createBooleanBinding(
                    () -> active.get() && writable.get() && !session.busy().get(), active, writable, session.busy());
            var editableSelection = editable.and(Bindings.isNotEmpty(selection));
            deleteSelection = new Command(editableSelection, () -> session.actions().delete(List.copyOf(selection)));
            restoreSelection = new Command(editableSelection.and(Bindings.createBooleanBinding(
                    () -> selection.stream().allMatch(item -> item.state().equals("TRASHED")), selection)),
                    () -> session.actions().restore(List.copyOf(selection)));
            emptyTrash = new Command(editable.and(Bindings.isNotEmpty(entries)), session.actions()::empty);
        }

        /**
         * Exposes observable summary for bindings in trash pane.
         *
         * @return the observable summary used by the view
         */
        public ReadOnlyStringProperty summaryProperty() {
            return selectionSummary.getReadOnlyProperty();
        }

        /**
         * Updates the observable trash inventory and its mutation permissions.
         *
         * @param snapshot current catalog and folder observations
         * @param canWrite whether the active archive allows persistent changes
         */
        private void update(LocalArchive.Snapshot snapshot, boolean canWrite) {
            writable.set(canWrite);
            deleted.setAll(snapshot.deletedEntries());
            entries.setAll(snapshot.trashItems());
            long failures = entries.stream().filter(item -> !item.error().isBlank()).count();
            selectionSummary.set(entries.size() + " Einträge · " + deleted.size() + " Dateien"
                    + (failures == 0 ? "" : " · " + failures + " fehlgeschlagene Vorgänge (erneut leeren zum Wiederholen)")
                    + (canWrite ? "" : " · Schreibgeschützt"));
        }

        /**
         * Opens the selected archive file using its format-specific viewer.
         *
         * @param entry archive entry to inspect or modify
         */
        private void openFile(Entry entry) {
            if (active.get() && !session.busy().get() && deleted.contains(entry)) session.actions().open(entry);
        }

        /**
         * Creates a guarded command to open the selected retained file.
         *
         * @param entry archive entry to inspect or modify
         * @return the command bound to this action
         */
        private Command open(Entry entry) {
            return new Command(Bindings.createBooleanBinding(
                    () -> active.get() && !session.busy().get() && deleted.contains(entry),
                    active, session.busy(), deleted), () -> session.actions().open(entry));
        }

        /**
         * Creates a guarded command to open the selected retained file.
         *
         * @param item entry targeted by the operation
         * @param showDirectory callback for navigating into the selected retained folder
         * @return the command bound to this action
         */
        private Command open(TrashItem item, Runnable showDirectory) {
            return new Command(Bindings.createBooleanBinding(
                    () -> active.get() && !session.busy().get() && entries.contains(item)
                            && item.state().equals("TRASHED") && (item.directory() || file(item) != null),
                    active, session.busy(), entries, deleted), () -> {
                        if (item.directory()) showDirectory.run();
                        else session.actions().open(file(item));
                    });
        }

        /**
         * Finds a retained file using its document identity.
         *
         * @param item entry targeted by the operation
         * @return a retained file using its document identity
         */
        private Entry file(TrashItem item) {
            return deleted.stream().filter(entry -> entry.path().equals(item.storagePath())).findFirst().orElse(null);
        }
    }

    /**
     * Selected trash entries and the open command available for their context menu.
     *
     * @param open command to open the selected item
     * @param selection items targeted by the command
     */
    public record ItemTarget(Command open, Presentation selection) {}
    /**
     * Open command bound to the file targeted by a trash context menu.
     *
     * @param open command to open the selected item
     */
    public record FileTarget(Command open) {}

    /** Connects the context menu entries to the actions available for the selected item. */
    @Singleton @ViewModelClass(ItemCommands.class)
    public static final class ItemMenuController {

        /** Creates an instance of {@code ItemMenuController}. */
        public ItemMenuController() {}
    }
    /** Connects the context menu entries to the actions available for the selected file. */
    @Singleton @ViewModelClass(FileCommands.class)
    public static final class FileMenuController {

        /** Creates an instance of {@code FileMenuController}. */
        public FileMenuController() {}
    }

    /** Actions available for the selected trash entries. */
    @Getter
    public static final class ItemCommands {
        /** Command for the open action in trash pane. */
        private final Command open;
        /** Command for the restore selection action in trash pane. */
        private final Command restoreSelection;
        /** Command for the delete selection action in trash pane. */
        private final Command deleteSelection;
        /**
         * Initializes the item commands for trash pane with the supplied target.
         *
         * @param target destination of the requested operation
         */
        public ItemCommands(ItemTarget target) {
            open = target.open();
            restoreSelection = target.selection().getRestoreSelection();
            deleteSelection = target.selection().getDeleteSelection();
        }
    }

    /** Actions available for files retained by the selected trash item. */
    @Getter
    public static final class FileCommands {
        /** Command for the open action in trash pane. */
        private final Command open;
        /**
         * Initializes the file commands for trash pane with the supplied target.
         *
         * @param target destination of the requested operation
         */
        public FileCommands(FileTarget target) { open = target.open(); }
    }

    /** Connects JavaFX selection, row menus, and keyboard navigation to the ViewModel. */
    @Singleton
    @ViewModelClass(Presentation.class)
    public static final class Controller implements HasViewModel, AutoCloseable {

        /** Creates an instance of {@code Controller}. */
        public Controller() {}

        /** Formatter for date in the archive interface. */
        private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withZone(ZoneId.systemDefault());
        /** FXML table view for items in the trash pane view. */
        @FXML TableView<TrashItem> items;
        /** FXML table view for files in the trash pane view. */
        @FXML private TableView<Entry> files;
        /** FXML button for delete in the trash pane view. */
        @FXML private Button delete;
        /** FXML button for empty in the trash pane view. */
        @FXML private Button empty;
        /** FXML label for file placeholder in the trash pane view. */
        @FXML private Label filePlaceholder;

        /** Shared observable state used by the trash table and its commands. */
        private Presentation presentation;
        /** Listener that refreshes actions when the account selection changes. */
        private final InvalidationListener selectionChanged = ignored -> {
            presentation.selection.setAll(items.getSelectionModel().getSelectedItems());
            showFiles();
        };
        /** FXML controllers retained for active context menu bindings. */
        private final ApplicationContext menuControllers = new ApplicationContext(TrashPane.class);
        /** Transient menu attached to the selected trash row. */
        private RowMenu menu;
        /** Subscriptions attached to the previously active row. */
        private Runnable detachRow;

        /** {@inheritDoc} */
        @Override
        public void setViewModel(ViewModel viewModel) {
            presentation = (Presentation) viewModel;
            presentation.view = this;
            items.setItems(presentation.entries);
            items.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
            items.getColumns().add(column("Name", item -> Path.of(item.originalPath()).getFileName().toString(), 190));
            items.getColumns().add(column("Ursprünglicher Ort", TrashItem::originalPath, 330));
            items.getColumns().add(column("Gelöscht am", item -> DATE.format(item.deletedAt()), 170));
            items.getColumns().add(column("Typ", item -> item.directory() ? "Ordner" : "Datei", 85));
            items.getColumns().add(column("Status", item -> item.error().isBlank()
                    ? item.state().equals("PURGING") ? "Wird endgültig entfernt" : "Im Papierkorb" : item.error(), 300));
            files.getColumns().add(column("Dateiname", Entry::name, 190));
            files.getColumns().add(column("Ursprünglicher Ort", LocalArchive::originalPath, 330));
            files.getColumns().add(column("Tags", entry -> String.join(", ", entry.tags()), 170));
            files.getColumns().add(column("Betreff", Entry::subject, 270));

            ArchiveIcons.TRASH.install(delete, "Löschen …");
            delete.setTooltip(new Tooltip("Ausgewählte Papierkorbeinträge endgültig löschen; Ordner samt Inhalt"));
            ArchiveIcons.EMPTY_TRASH.install(empty, "Papierkorb leeren …");
            items.getSelectionModel().getSelectedItems().addListener(selectionChanged);
            items.setOnContextMenuRequested(event -> showRowMenu(items, event, this::itemContextMenu));
            files.setOnContextMenuRequested(event -> showRowMenu(files, event, entry -> {
                files.getSelectionModel().select(entry);
                clearMenu();
                return showMenu("TrashFileMenu.fxml", new FileTarget(presentation.open(entry)));
            }));
            items.setOnKeyPressed(event -> {
                if (event.getCode() == KeyCode.DELETE && presentation.getDeleteSelection().getCanExecute().get()) {
                    presentation.getDeleteSelection().execute();
                    event.consume();
                }
            });
            files.setOnMouseClicked(event -> {
                if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) openSelectedFile();
            });
            files.setOnKeyPressed(event -> {
                if (event.getCode() == KeyCode.ENTER) {
                    openSelectedFile();
                    event.consume();
                }
            });
            items.setOnMouseClicked(event -> {
                if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) {
                    var selected = items.getSelectionModel().getSelectedItem();
                    if (selected != null && !selected.directory()) openSelectedFile();
                    else files.requestFocus();
                }
            });
        }

        /** {@inheritDoc} */
        @Override
        public void close() {
            if (presentation == null) return;
            clearMenu();
            presentation.active.set(false);
            presentation.view = null;
            items.getSelectionModel().getSelectedItems().removeListener(selectionChanged);
            items.setOnKeyPressed(null);
            items.setOnMouseClicked(null);
            files.setOnKeyPressed(null);
            files.setOnMouseClicked(null);
            items.setOnContextMenuRequested(null);
            files.setOnContextMenuRequested(null);
        }

        /**
         * Displays actions for the trash row receiving the context request.
         *
         * @param <T> type of the value produced by the operation
         * @param table table or schema object being queried
         * @param event JavaFX event delivered by the control
         * @param create whether to create a missing catalog or storage object
         */
        private <T> void showRowMenu(TableView<T> table, ContextMenuEvent event, Function<T, ContextMenu> create) {
            Node target = event.getTarget() instanceof Node node ? node : null;
            while (target != null && target != table) {
                if (target instanceof TableRow<?> row && row.getTableView() == table && !row.isEmpty()) {
                    var requested = create.apply(table.getItems().get(row.getIndex()));
                    InvalidationListener recycled = ignored -> requested.hide();
                    row.itemProperty().addListener(recycled);
                    detachRow = () -> row.itemProperty().removeListener(recycled);
                    requested.show(row, event.getScreenX(), event.getScreenY());
                    event.consume();
                    return;
                }
                target = target.getParent();
            }
        }

        /**
         * Builds the context menu for the selected trash item.
         *
         * @param item entry targeted by the operation
         * @return the context menu for the selected trash item
         */
        private ContextMenu itemContextMenu(TrashItem item) {
            clearMenu();
            var selectionModel = items.getSelectionModel();
            if (!selectionModel.getSelectedItems().contains(item)) {
                selectionModel.clearSelection();
                selectionModel.select(item);
            }
            var open = presentation.open(item, () -> {
                selectionModel.clearSelection();
                selectionModel.select(item);
                files.requestFocus();
            });
            return showMenu("TrashRowMenu.fxml", new ItemTarget(open, presentation));
        }

        /**
         * Displays a context menu bound to the current trash selection.
         *
         * @param resource resource path or key to resolve
         * @param target destination of the requested operation
         * @return menu whose actions are bound to the targeted row
         */
        private ContextMenu showMenu(String resource, Object target) {
            menu = new RowMenu(resource, target, menuControllers);
            menu.popup.setOnHidden(event -> clearMenu());
            return menu.popup;
        }

        /** Releases a transient context menu and its bindings. */
        private void clearMenu() {
            if (detachRow != null) {
                detachRow.run();
                detachRow = null;
            }
            if (menu != null) {
                menu.close();
                menu = null;
            }
        }

        /**
         * Refreshes trash rows and preserves any surviving selected item identifiers.
         *
         * @param snapshot current catalog and folder observations
         * @param canWrite whether the active archive allows persistent changes
         */
        void update(LocalArchive.Snapshot snapshot, boolean canWrite) {
            var ids = presentation.selection.stream().map(TrashItem::id).toList();
            presentation.update(snapshot, canWrite);
            var selectionModel = items.getSelectionModel();
            for (var item : items.getItems()) {
                if (ids.contains(item.id())) selectionModel.select(item);
            }
            if (selectionModel.isEmpty() && !items.getItems().isEmpty()) selectionModel.selectFirst();
            showFiles();
        }

        /** Opens the selected file retained in archive trash. */
        private void openSelectedFile() {
            var selected = files.getSelectionModel().getSelectedItem();
            if (selected != null) presentation.openFile(selected);
        }

        /** Displays the files belonging to the selected trash item. */
        private void showFiles() {
            var selected = presentation.selection;
            filePlaceholder.setText(selected.isEmpty()
                    ? "Einen Papierkorbeintrag auswählen, um dessen Dateien anzuzeigen."
                    : "Die ausgewählten Einträge enthalten keine verfügbaren Dateien.");
            files.getItems().setAll(presentation.deleted.stream().filter(entry -> selected.stream().anyMatch(item ->
                    entry.path().equals(item.storagePath()) || entry.path().startsWith(item.storagePath() + "/"))).toList());
            if (!files.getItems().isEmpty()) files.getSelectionModel().selectFirst();
        }

        /**
         * Creates a trash table column backed by the supplied value mapping.
         *
         * @param <T> type of the value produced by the operation
         * @param title heading displayed above this table column
         * @param text text to parse, index or display
         * @param width requested display width
         * @return column definition to inspect or update
         */
        private static <T> TableColumn<T, String> column(String title, Function<T, String> text, double width) {
            var column = new TableColumn<T, String>(title);
            column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(text.apply(cell.getValue())));
            column.setPrefWidth(width);
            return column;
        }
    }
}
