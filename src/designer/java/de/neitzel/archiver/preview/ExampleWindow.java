package de.neitzel.archiver.preview;

import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.archiver.ui.ArchiveWindowModel;
import de.neitzel.fx.docking.*;
import de.neitzel.fx.view.Command;
import java.util.*;
import javafx.beans.property.*;
import javafx.scene.control.*;
import javafx.stage.Stage;
import javafx.util.Subscription;

/** Fresh, in-memory state for the production ArchiveWindow.fxml and its controller. */
public final class ExampleWindow implements ArchiveWindowModel {
    private final StringProperty status = new SimpleStringProperty("Vorschau · Bereit");
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final SimpleBooleanProperty opened = new SimpleBooleanProperty();
    private int actions;
    private DockingManager manager;
    private Subscription attachment = Subscription.EMPTY;

    private final java.util.function.BiConsumer<DockingManager, Destinations> openTabs;

    public ExampleWindow() { this(ExampleWindow::overview); }
    public ExampleWindow(java.util.function.BiConsumer<DockingManager, Destinations> openTabs) {
        this.openTabs = openTabs;
    }

    private static void overview(DockingManager manager, Destinations destinations) {
        var document = new javafx.scene.layout.VBox(8,
                new Label("Dokument im Beispielarchiv"),
                new Label("Rechnungen / Musterrechnung.pdf"));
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
        var commands = new LinkedHashMap<String, Command>();
        for (String name : List.of("open", "openReadOnly", "closeArchive", "overview", "refresh", "rebuild", "importFile", "singleFile", "preferences", "find", "rules", "naming", "tags", "move", "duplicate", "pending", "showFile", "showPlace", "openFile", "slideshow", "manageMail", "trash")) {
            commands.put(name, new Command(name.equals("trash") ? opened : busy.not(), () -> execute(name)));
        }
        return commands;
    }

    private void execute(String name) {
        String message = switch (name) {
            case "open" -> "Beispielarchiv geöffnet";
            case "openReadOnly" -> "Beispielarchiv schreibgeschützt geöffnet";
            case "trash" -> "Beispielpapierkorb geöffnet";
            default -> name;
        };
        if (name.equals("open") || name.equals("openReadOnly")) opened.set(true);
        status.set("Vorschau · " + message + " · " + ++actions);
    }

    public void configureWindow(TreeView<Folder> folders, Button trash, DockPane pane) {
        var root = new TreeItem<>(new Folder("Beispiel", "", "Beispielordner", null));
        root.getChildren().add(new TreeItem<>(new Folder("Rechnungen", "Beispiel", "Rechnungen", null)));
        root.getChildren().add(new TreeItem<>(new Folder("Schriftverkehr", "Beispiel", "Schriftverkehr", null)));
        root.setExpanded(true);
        folders.setRoot(root);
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
        if (manager != null) {
            manager.requestManagerClose();
            manager = null;
        }
    }
}
