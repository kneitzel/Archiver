package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.core.LocalArchive.TrashItem;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;
import java.util.function.Function;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;

/** Archive-local trash, with original locations and a file list for selected folders. */
final class TrashPane extends VBox {
    interface Actions {
        void open(Entry entry);
        void restore(List<TrashItem> items);
        void delete(List<TrashItem> items);
        void empty();
    }
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());
    private final TableView<TrashItem> items = new TableView<>(FXCollections.observableArrayList());
    private final TableView<Entry> files = new TableView<>(FXCollections.observableArrayList());
    private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
    private final Label summary = new Label();
    private List<Entry> deleted = List.of();
    private final ObservableBooleanValue busy;
    private final Actions actions;

    TrashPane(ObservableBooleanValue busy, Actions actions) {
        this.busy = busy;
        this.actions = actions;
        setId("archive-trash");
        setPadding(new Insets(12));
        setSpacing(8);
        items.setId("trash-items");
        files.setId("trash-files");
        items.setPlaceholder(new Label("Der Papierkorb ist leer."));
        files.setPlaceholder(new Label("Einen Papierkorbeintrag auswählen, um dessen Dateien anzuzeigen."));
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
        Runnable openFile = () -> {
            var selected = files.getSelectionModel().getSelectedItem();
            if (!busy.get() && selected != null) actions.open(selected);
        };
        var delete = ArchiveIcons.TRASH.button("Löschen …");
        delete.setId("trash-delete");
        delete.setTooltip(new Tooltip("Ausgewählte Papierkorbeinträge endgültig löschen; Ordner samt Inhalt"));
        delete.disableProperty().bind(Bindings.createBooleanBinding(this::cannotDelete,
                busy, writable, items.getSelectionModel().getSelectedItems()));
        delete.setOnAction(event -> deleteSelected());
        var empty = ArchiveIcons.EMPTY_TRASH.button("Papierkorb leeren …");
        empty.setId("trash-empty");
        empty.disableProperty().bind(Bindings.createBooleanBinding(
                () -> busy.get() || !writable.get() || items.getItems().isEmpty(), busy, writable, items.getItems()));
        empty.setOnAction(event -> actions.empty());
        var spacer = new Region();
        spacer.setMinWidth(0);
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var toolbar = new ToolBar(delete, spacer, empty);
        items.getSelectionModel().getSelectedItems().addListener((javafx.beans.InvalidationListener) value -> showFiles());
        items.setRowFactory(table -> {
            var row = new TableRow<TrashItem>();
            row.setOnContextMenuRequested(event -> {
                if (row.isEmpty()) return;
                if (row.getContextMenu() != null) row.getContextMenu().hide();
                var menu = itemContextMenu(row.getItem());
                row.setContextMenu(menu);
                menu.show(row, event.getScreenX(), event.getScreenY());
                event.consume();
            });
            row.itemProperty().addListener((property, old, item) -> {
                if (row.getContextMenu() != null) row.getContextMenu().hide();
                row.setContextMenu(null);
            });
            return row;
        });
        files.setRowFactory(table -> {
            var row = new TableRow<Entry>();
            row.setOnContextMenuRequested(event -> {
                if (row.isEmpty()) return;
                files.getSelectionModel().select(row.getItem());
                if (row.getContextMenu() != null) row.getContextMenu().hide();
                var menu = fileContextMenu(row.getItem());
                row.setContextMenu(menu);
                menu.show(row, event.getScreenX(), event.getScreenY());
                event.consume();
            });
            row.itemProperty().addListener((property, old, item) -> {
                if (row.getContextMenu() != null) row.getContextMenu().hide();
                row.setContextMenu(null);
            });
            return row;
        });
        items.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DELETE && !cannotDelete()) { deleteSelected(); event.consume(); }
        });
        files.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) openFile.run();
        });
        files.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER) { openFile.run(); event.consume(); }
        });
        items.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) {
                var selected = items.getSelectionModel().getSelectedItem();
                if (selected != null && !selected.directory()) openFile.run();
                else files.requestFocus();
            }
        });
        var split = new SplitPane(items, files);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.6);
        getChildren().addAll(new Label("Papierkorb"), toolbar, summary, split);
        VBox.setVgrow(split, Priority.ALWAYS);
    }

    ContextMenu itemContextMenu(TrashItem item) {
        if (!items.getSelectionModel().getSelectedItems().contains(item)) {
            items.getSelectionModel().clearSelection();
            items.getSelectionModel().select(item);
        }
        var open = new MenuItem("Öffnen");
        open.disableProperty().bind(Bindings.createBooleanBinding(() -> busy.get() || !item.state().equals("TRASHED")
                        || !item.directory() && deleted.stream().noneMatch(entry -> entry.path().equals(item.storagePath())), busy));
        open.setOnAction(event -> {
            if (busy.get()) return;
            if (item.directory()) {
                items.getSelectionModel().clearSelection(); items.getSelectionModel().select(item); files.requestFocus();
            } else deleted.stream().filter(entry -> entry.path().equals(item.storagePath())).findFirst().ifPresent(actions::open);
        });
        var restore = new MenuItem("Wiederherstellen …");
        restore.setId("trash-restore");
        restore.disableProperty().bind(Bindings.createBooleanBinding(() -> cannotDelete()
                        || items.getSelectionModel().getSelectedItems().stream().anyMatch(selected -> !selected.state().equals("TRASHED")),
                busy, writable, items.getSelectionModel().getSelectedItems()));
        restore.setOnAction(event -> { if (!restore.isDisable()) actions.restore(List.copyOf(items.getSelectionModel().getSelectedItems())); });
        var delete = new MenuItem("Endgültig löschen …");
        delete.setId("trash-delete-item");
        delete.disableProperty().bind(Bindings.createBooleanBinding(this::cannotDelete,
                busy, writable, items.getSelectionModel().getSelectedItems()));
        delete.setOnAction(event -> deleteSelected());
        return new ContextMenu(open, restore, new SeparatorMenuItem(), delete);
    }

    ContextMenu fileContextMenu(Entry entry) {
        var open = new MenuItem("Öffnen");
        open.disableProperty().bind(Bindings.createBooleanBinding(busy::get, busy));
        open.setOnAction(event -> { if (!busy.get()) actions.open(entry); });
        return new ContextMenu(open);
    }

    private boolean cannotDelete() { return busy.get() || !writable.get() || items.getSelectionModel().getSelectedItems().isEmpty(); }
    private void deleteSelected() { if (!cannotDelete()) actions.delete(List.copyOf(items.getSelectionModel().getSelectedItems())); }

    void update(LocalArchive.Snapshot snapshot, boolean canWrite) {
        writable.set(canWrite);
        deleted = snapshot.deletedEntries();
        var selected = items.getSelectionModel().getSelectedItems().stream().map(TrashItem::id).toList();
        items.getItems().setAll(snapshot.trashItems());
        for (var item : items.getItems()) if (selected.contains(item.id())) items.getSelectionModel().select(item);
        if (items.getSelectionModel().isEmpty() && !items.getItems().isEmpty()) items.getSelectionModel().selectFirst();
        long failures = snapshot.trashItems().stream().filter(item -> !item.error().isBlank()).count();
        summary.setText(snapshot.trashItems().size() + " Einträge · " + snapshot.deletedEntries().size() + " Dateien"
                + (failures == 0 ? "" : " · " + failures + " fehlgeschlagene Vorgänge (erneut leeren zum Wiederholen)")
                + (canWrite ? "" : " · Schreibgeschützt"));
        showFiles();
    }

    private void showFiles() {
        var selected = items.getSelectionModel().getSelectedItems();
        files.setPlaceholder(new Label(selected.isEmpty() ? "Einen Papierkorbeintrag auswählen, um dessen Dateien anzuzeigen."
                : "Die ausgewählten Einträge enthalten keine verfügbaren Dateien."));
        files.getItems().setAll(deleted.stream().filter(entry -> selected.stream().anyMatch(item ->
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
