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
    interface Actions {
        void open(Entry entry);
        void restore(List<TrashItem> items);
        void delete(List<TrashItem> items);
        void empty();
    }

    record Session(ObservableBooleanValue busy, Actions actions) {}

    private final ViewModelContext models = new ViewModelContext();
    private final Presentation presentation;

    TrashPane(ObservableBooleanValue busy, Actions actions) {
        var context = new ApplicationContext(TrashPane.class);
        var loaded = ViewLoader.load(TrashPane.class.getResource("TrashPane.fxml"), new Session(busy, actions),
                context, models);
        presentation = (Presentation) loaded.getViewModel();
        getChildren().add(loaded.getRoot());
        setId("archive-trash");
        setVgrow(loaded.getRoot(), Priority.ALWAYS);
    }

    ContextMenu itemContextMenu(TrashItem item) {
        return presentation.view.itemContextMenu(item);
    }

    void update(LocalArchive.Snapshot snapshot, boolean canWrite) {
        presentation.view.update(snapshot, canWrite);
    }

    @Override
    public void close() {
        models.close();
    }

    /** Holds the current archive snapshot and the actions shared by all affordances. */
    public static final class Presentation extends ViewModel {
        private final Session session;
        private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
        private final SimpleBooleanProperty active = new SimpleBooleanProperty(true);
        private final ReadOnlyStringWrapper summary = new ReadOnlyStringWrapper();
        private final ObservableList<TrashItem> entries = FXCollections.observableArrayList();
        private final ObservableList<TrashItem> selection = FXCollections.observableArrayList();
        private final ObservableList<Entry> deleted = FXCollections.observableArrayList();
        @Getter private final Command deleteSelection;
        @Getter private final Command restoreSelection;
        @Getter private final Command emptyTrash;
        private Controller view;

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

        public ReadOnlyStringProperty summaryProperty() {
            return summary.getReadOnlyProperty();
        }

        private void update(LocalArchive.Snapshot snapshot, boolean canWrite) {
            writable.set(canWrite);
            deleted.setAll(snapshot.deletedEntries());
            entries.setAll(snapshot.trashItems());
            long failures = entries.stream().filter(item -> !item.error().isBlank()).count();
            summary.set(entries.size() + " Einträge · " + deleted.size() + " Dateien"
                    + (failures == 0 ? "" : " · " + failures + " fehlgeschlagene Vorgänge (erneut leeren zum Wiederholen)")
                    + (canWrite ? "" : " · Schreibgeschützt"));
        }

        private void openFile(Entry entry) {
            if (active.get() && !session.busy().get() && deleted.contains(entry)) session.actions().open(entry);
        }

        private Command open(Entry entry) {
            return new Command(Bindings.createBooleanBinding(
                    () -> active.get() && !session.busy().get() && deleted.contains(entry),
                    active, session.busy(), deleted), () -> session.actions().open(entry));
        }

        private Command open(TrashItem item, Runnable showDirectory) {
            return new Command(Bindings.createBooleanBinding(
                    () -> active.get() && !session.busy().get() && entries.contains(item)
                            && item.state().equals("TRASHED") && (item.directory() || file(item) != null),
                    active, session.busy(), entries, deleted), () -> {
                        if (item.directory()) showDirectory.run();
                        else session.actions().open(file(item));
                    });
        }

        private Entry file(TrashItem item) {
            return deleted.stream().filter(entry -> entry.path().equals(item.storagePath())).findFirst().orElse(null);
        }
    }

    public record ItemTarget(Command open, Presentation selection) {}
    public record FileTarget(Command open) {}

    @Singleton @ViewModelClass(ItemCommands.class)
    public static final class ItemMenuController {}
    @Singleton @ViewModelClass(FileCommands.class)
    public static final class FileMenuController {}

    @Getter
    public static final class ItemCommands {
        private final Command open, restoreSelection, deleteSelection;
        public ItemCommands(ItemTarget target) {
            open = target.open();
            restoreSelection = target.selection().getRestoreSelection();
            deleteSelection = target.selection().getDeleteSelection();
        }
    }

    @Getter
    public static final class FileCommands {
        private final Command open;
        public FileCommands(FileTarget target) { open = target.open(); }
    }

    /** Connects JavaFX selection, row menus, and keyboard navigation to the ViewModel. */
    @Singleton
    @ViewModelClass(Presentation.class)
    public static final class Controller implements HasViewModel, AutoCloseable {
        private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withZone(ZoneId.systemDefault());
        @FXML TableView<TrashItem> items;
        @FXML private TableView<Entry> files;
        @FXML private Button delete;
        @FXML private Button empty;
        @FXML private Label filePlaceholder;

        private Presentation presentation;
        private final InvalidationListener selectionChanged = ignored -> {
            presentation.selection.setAll(items.getSelectionModel().getSelectedItems());
            showFiles();
        };
        private final ApplicationContext menuControllers = new ApplicationContext(TrashPane.class);
        private RowMenu menu;
        private Runnable detachRow;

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

        private ContextMenu showMenu(String resource, Object target) {
            menu = new RowMenu(resource, target, menuControllers);
            menu.popup.setOnHidden(event -> clearMenu());
            return menu.popup;
        }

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

        private void openSelectedFile() {
            var selected = files.getSelectionModel().getSelectedItem();
            if (selected != null) presentation.openFile(selected);
        }

        private void showFiles() {
            var selected = presentation.selection;
            filePlaceholder.setText(selected.isEmpty()
                    ? "Einen Papierkorbeintrag auswählen, um dessen Dateien anzuzeigen."
                    : "Die ausgewählten Einträge enthalten keine verfügbaren Dateien.");
            files.getItems().setAll(presentation.deleted.stream().filter(entry -> selected.stream().anyMatch(item ->
                    entry.path().equals(item.storagePath()) || entry.path().startsWith(item.storagePath() + "/"))).toList());
            if (!files.getItems().isEmpty()) files.getSelectionModel().selectFirst();
        }

        private static <T> TableColumn<T, String> column(String title, Function<T, String> text, double width) {
            var column = new TableColumn<T, String>(title);
            column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(text.apply(cell.getValue())));
            column.setPrefWidth(width);
            return column;
        }
    }
}
