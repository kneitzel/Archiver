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
    /** Ready used by example window. */
    private static final String READY = "Bereit";
    /** First scan used by example window. */
    private static final String FIRST_SCAN = "Erster Scan";
    /** Scan used by example window. */
    private static final String SCAN = "Hintergrundscan";
    /** Working used by example window. */
    private static final String WORKING = "Beschäftigt";
    /** Reading used by example window. */
    private static final String READING = "Dokument lädt";
    /** Invoice used by example window. */
    private static final String INVOICE = "Rechnungen / Musterrechnung.pdf";

    /** Status feedback shown after executing a simulated window command. */
    private final StringProperty previewStatus = new SimpleStringProperty("Vorschau · Bereit");
    /** Simulates the busy state that disables commands in the preview. */
    private final SimpleBooleanProperty previewBusy = new SimpleBooleanProperty();
    /** Observable opened used by example window. */
    private final SimpleBooleanProperty opened = new SimpleBooleanProperty();
    /** Whether the active archive permits persistent changes. */
    private final SimpleBooleanProperty writable = new SimpleBooleanProperty();
    /** Observable folder selected used by example window. */
    private final SimpleBooleanProperty folderSelected = new SimpleBooleanProperty();
    /** Observable entry used by example window. */
    private final StringProperty entry = new SimpleStringProperty();
    /** Observable activity used by example window. */
    private final StringProperty activity = new SimpleStringProperty(READY);
    /** Control used to display or edit folders in example window. */
    private TreeView<Folder> folders;
    /** Designer session managing the example trash window. */
    private WindowTrash trashSession;
    /** Number of simulated archive actions executed in this session. */
    private int actions;
    /** Docking manager that locates, opens and activates workspace tabs. */
    private DockingManager manager;
    /** MIME part selected for opening or export. */
    private Subscription attachment = Subscription.EMPTY;

    /** Callback that populates the example's document docking area. */
    private final java.util.function.BiConsumer<DockingManager, Destinations> openTabs;

    /** Initializes the example window. */
    public ExampleWindow() { this.openTabs = this::overview; }
    /**
     * Initializes the example window with the supplied open tabs.
     *
     * @param openTabs callback that installs document tabs in the example docking layout
     */
    public ExampleWindow(java.util.function.BiConsumer<DockingManager, Destinations> openTabs) {
        this.openTabs = openTabs;
        opened.set(true);
        writable.set(true);
    }

    /**
     * Builds the preview overview and installs it in the example docking layout.
     *
     * @param manager docking manager responsible for the active layout
     * @param destinations resolved docking or placement destinations
     */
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

    /**
     * Exposes observable status for bindings in example window.
     *
     * @return the observable status used by the view
     */
    public StringProperty statusProperty() { return previewStatus; }
    /**
     * Exposes observable busy for bindings in example window.
     *
     * @return the observable busy used by the view
     */
    public SimpleBooleanProperty busyProperty() { return previewBusy; }

    /**
     * Provides the commands bound to this archive window.
     *
     * @return the resulting entries keyed for lookup
     */
    public Map<String, Command> windowCommands() {
        return ArchiveWindowCommands.create(previewBusy, activity.isEqualTo(FIRST_SCAN).or(activity.isEqualTo(SCAN)),
                opened, activity.isNotEqualTo(READING), activity.isEqualTo(FIRST_SCAN), folderSelected,
                writable, entry.isNotNull(), entry.isEqualTo(INVOICE), this::execute);
    }

    /**
     * Applies the selected window command to the simulated archive session.
     *
     * @param name name used to register, select or present the item
     */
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
                trashSession.show(folders.getScene().getWindow(), previewBusy, writable.get());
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
        previewStatus.set("Vorschau · " + message + " · " + ++actions);
    }

    /**
     * Creates sample folder choices for the designer preview.
     *
     * @return root directory or model that bounds this operation
     */
    private static TreeItem<Folder> sampleFolders() {
        var root = new TreeItem<>(new Folder("Beispiel", "", "Beispielordner", null));
        root.getChildren().add(new TreeItem<>(new Folder("Rechnungen", "Beispiel", "Rechnungen", null)));
        root.getChildren().add(new TreeItem<>(new Folder("Schriftverkehr", "Beispiel", "Schriftverkehr", null)));
        root.setExpanded(true);
        return root;
    }

    /**
     * Connects the sample folder tree, trash control and docking surface to the preview model.
     *
     * @param folders folder navigation tree owned by the window
     * @param trash trash inventory or control used by the view
     * @param pane JavaFX container being configured
     */
    public void configureWindow(TreeView<Folder> folders, Button trash, DockPane pane) {
        this.folders = folders;
        folders.setRoot(opened.get() ? sampleFolders() : null);
        folderSelected.bind(folders.getSelectionModel().selectedItemProperty().isNotNull());
        previewBusy.bind(activity.isEqualTo(FIRST_SCAN).or(activity.isEqualTo(SCAN)).or(activity.isEqualTo(WORKING)));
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

    /**
     * Rebuilds the recent archive or catalog menu from saved locations.
     *
     * @param recent recent locations supplied to the menu
     */
    public void populateRecent(Menu recent) {
        var entry = new MenuItem("Beispielarchiv");
        entry.setOnAction(e -> execute("open"));
        recent.getItems().setAll(entry);
    }

    /** Unsubscribes preview bindings and closes the temporary window state. */
    public void releaseWindowControls() {
        attachment.unsubscribe();
        folderSelected.unbind();
        previewBusy.unbind();
        if (trashSession != null) trashSession.close();
        folders = null;
        if (manager != null) {
            manager.requestManagerClose();
            manager = null;
        }
    }
}
