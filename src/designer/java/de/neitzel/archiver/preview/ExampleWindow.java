package de.neitzel.archiver.preview;

import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.ui.ArchiveWindowCommands;
import de.neitzel.archiver.ui.ArchiveWindowModel;
import de.neitzel.archiver.ui.ManagementExamples.WindowTrash;
import de.neitzel.fx.docking.*;
import de.neitzel.fx.view.Command;
import java.util.*;
import javafx.beans.property.*;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.util.Subscription;

/** Fresh, in-memory state for the production ArchiveWindow.fxml and its controller. */
public final class ExampleWindow implements ArchiveWindowModel {
    private static final String READY = "Bereit";
    private static final String FIRST_SCAN = "Erster Scan";
    private static final String SCAN = "Hintergrundscan";
    private static final String WORKING = "Beschäftigt";
    private static final String READING = "Dokument lädt";
    private static final String INVOICE = "Rechnungen / Musterrechnung.pdf";

    private final StringProperty status = new SimpleStringProperty("Vorschau · Bereit");
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final SimpleBooleanProperty opened = new SimpleBooleanProperty();
    private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
    private final SimpleBooleanProperty folderSelected = new SimpleBooleanProperty();
    private final StringProperty entry = new SimpleStringProperty();
    private final StringProperty activity = new SimpleStringProperty(READY);
    private TreeView<Folder> folders;
    private WindowTrash trashSession;
    private int actions;
    private DockingManager manager;
    private Subscription attachment = Subscription.EMPTY;

    private final java.util.function.BiConsumer<DockingManager, Destinations> openTabs;

    public ExampleWindow() { this.openTabs = this::overview; }
    public ExampleWindow(java.util.function.BiConsumer<DockingManager, Destinations> openTabs) {
        this.openTabs = openTabs;
        opened.set(true);
        writable.set(true);
    }

    private void overview(DockingManager manager, Destinations destinations) {
        var document = new javafx.scene.layout.VBox(8,
                new Label("Dokument im Beispielarchiv"),
                new Label(INVOICE));
        var entries = new ChoiceBox<String>();
        entries.setId("example-entry");
        entries.getItems().addAll(INVOICE, "Post / Servergebundene Nachricht.eml");
        entries.valueProperty().bindBidirectional(entry);
        entries.disableProperty().bind(opened.not());
        var clear = new Button("Auswahl aufheben");
        clear.setOnAction(event -> entry.set(null));
        clear.disableProperty().bind(entry.isNull());
        var phase = new ChoiceBox<String>();
        phase.setId("example-activity");
        phase.getItems().setAll(READY, FIRST_SCAN, SCAN, WORKING, READING);
        phase.valueProperty().bindBidirectional(activity);
        phase.disableProperty().bind(opened.not());
        document.getChildren().addAll(new Label("Ausgewählter Beispieleintrag"), entries, clear,
                new Label("Archivzustand"), phase);
        document.setPadding(new javafx.geometry.Insets(12));
        var example = new Dockable(new DockableId("example"), document);
        example.setTitle("Beispieldokument");
        var details = new Dockable(new DockableId("example-details"), new Label("Belegnummer RE-2026-042"));
        details.setTitle("Dokumentdetails");
        manager.open(details, DockTarget.area(destinations.details()));
        manager.open(example, DockTarget.area(destinations.documents()));
    }

    public StringProperty statusProperty() { return status; }
    public SimpleBooleanProperty busyProperty() { return busy; }

    public Map<String, Command> windowCommands() {
        return ArchiveWindowCommands.create(busy, activity.isEqualTo(FIRST_SCAN).or(activity.isEqualTo(SCAN)),
                opened, activity.isNotEqualTo(READING), activity.isEqualTo(FIRST_SCAN), folderSelected,
                writable, entry.isNotNull(), entry.isEqualTo(INVOICE), this::execute);
    }

    private void execute(String name) {
        String message = switch (name) {
            case "open", "openReadOnly", "closeArchive" -> {
                if (trashSession != null) trashSession.close();
                trashSession = null;
                entry.set(null);
                activity.set(READY);
                opened.set(!name.equals("closeArchive"));
                writable.set(name.equals("open"));
                folders.getSelectionModel().clearSelection();
                folders.setRoot(opened.get() ? sampleFolders() : null);
                yield switch (name) {
                    case "open" -> "Beispielarchiv geöffnet";
                    case "openReadOnly" -> "Beispielarchiv schreibgeschützt geöffnet";
                    default -> "Beispielarchiv geschlossen";
                };
            }
            case "trash" -> {
                if (trashSession == null) trashSession = new WindowTrash();
                trashSession.show(folders.getScene().getWindow(), busy, writable.get());
                yield "Beispielpapierkorb geöffnet";
            }
            case "refresh", "rebuild" -> {
                activity.set(SCAN);
                javafx.application.Platform.runLater(() -> {
                    if (SCAN.equals(activity.get())) activity.set(READY);
                });
                yield "Beispielarchiv neu eingelesen";
            }
            default -> name;
        };
        status.set("Vorschau · " + message + " · " + ++actions);
    }

    private static TreeItem<Folder> sampleFolders() {
        var root = new TreeItem<>(new Folder("Beispiel", "", "Beispielordner", null));
        root.getChildren().add(new TreeItem<>(new Folder("Rechnungen", "Beispiel", "Rechnungen", null)));
        root.getChildren().add(new TreeItem<>(new Folder("Schriftverkehr", "Beispiel", "Schriftverkehr", null)));
        root.setExpanded(true);
        return root;
    }

    public void configureWindow(TreeView<Folder> folders, Button trash, DockPane pane) {
        this.folders = folders;
        folders.setRoot(opened.get() ? sampleFolders() : null);
        folderSelected.bind(folders.getSelectionModel().selectedItemProperty().isNotNull());
        busy.bind(activity.isEqualTo(FIRST_SCAN).or(activity.isEqualTo(SCAN)).or(activity.isEqualTo(WORKING)));
        folders.setCellFactory(tree -> new TreeCell<>() {
            protected void updateItem(Folder folder, boolean empty) {
                super.updateItem(folder, empty);
                setText(empty || folder == null ? null : folder.name());
            }
        });
        trash.setText("Papierkorb");
        attachment = pane.sceneProperty().flatMap(javafx.scene.Scene::windowProperty).subscribe(window -> {
            if (window instanceof Stage stage && manager == null) {
                var screen = javafx.stage.Screen.getPrimary().getVisualBounds();
                stage.setWidth(Math.min(1330, screen.getWidth()));
                stage.setHeight(Math.min(690, screen.getHeight()));
                manager = DockingManager.attach(stage, pane, new DockingOptions());
                openTabs.accept(manager, Destinations.from(pane.getInitialLayout()));
            }
        });
    }

    public void populateRecent(Menu recent) {
        var entry = new MenuItem("Beispielarchiv");
        entry.setOnAction(e -> execute("open"));
        recent.getItems().setAll(entry);
    }

    public void releaseWindowControls() {
        attachment.unsubscribe();
        folderSelected.unbind();
        busy.unbind();
        if (trashSession != null) trashSession.close();
        folders = null;
        if (manager != null) {
            manager.requestManagerClose();
            manager = null;
        }
    }
}
