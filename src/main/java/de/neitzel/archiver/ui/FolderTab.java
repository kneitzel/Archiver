package de.neitzel.archiver.ui;

import de.neitzel.archiver.ui.FolderContents.Row;
import de.neitzel.fx.control.ToolBarPane;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.DataGrid;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import java.util.List;
import java.util.function.Function;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.binding.BooleanExpression;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.collections.ObservableList;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.util.Subscription;
import javafx.event.EventHandler;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import lombok.Getter;
import lombok.experimental.Accessors;

/** Connects the folder tab's FXML controls to its search and presentation state. */
@Singleton
@ViewModelClass(FolderTab.State.class)
public final class FolderTab implements HasViewModel, AutoCloseable {

    /** Creates an instance of {@code FolderTab}. */
    public FolderTab() {}

    /** FXML choice box for view in the folder tab view. */
    @FXML private ChoiceBox<View> view;
    /** FXML choice box for grouping in the folder tab view. */
    @FXML private ChoiceBox<Grouping> grouping;
    /** FXML button for places in the folder tab view. */
    @FXML private Button places;
    /** FXML tool bar pane for find in the folder tab view. */
    @FXML private ToolBarPane find;
    /** Keyboard handler attached to the find field while the tab is open. */
    private final EventHandler<KeyEvent> searchKeys = this::searchKeyPressed;
    /** FXML text field for search in the folder tab view. */
    @FXML TextField search;
    /** FXML data grid for grid in the folder tab view. */
    @FXML DataGrid<String, Row> grid;
    /** Source that applies filename ordering before the grid selects a page. */
    private FolderGridSource source;
    /** Reloads the external source when the folder projection changes. */
    private Subscription rowChanges = Subscription.EMPTY;
    /** FXML combo box for profiles in the folder tab view. */
    @FXML ComboBox<String> profiles;
    /** FXML button for save profile in the folder tab view. */
    @FXML Button saveProfile;
    /** FXML button for clear layout in the folder tab view. */
    @FXML Button clearLayout;
    /** FXML button for manage profiles in the folder tab view. */
    @FXML Button manageProfiles;
    /** State captured for subsequent processing. */
    private State state;

    /** Mode selecting a direct folder listing or a recursive file view. */
    enum View {
        /** Folders option in the view selection. */
        FOLDERS("Ordner anzeigen"),
        /** Recursive option in the view selection. */
        RECURSIVE("Dateien rekursiv anzeigen");

        /** Human-readable label presented in the interface. */
        private final String label;

        /**
         * Initializes the view for folder tab with the supplied label.
         *
         * @param label human-readable label presented in the interface
         */
        View(String label) { this.label = label; }
        /** {@inheritDoc} */
        @Override public String toString() { return label; }
    }

    /** Preset grid grouping identified by its ordered column attributes. */
    enum Grouping {
        /** None option in the grouping selection. */
        NONE("Keine Gruppierung", List.of()),
        /** Folder option in the grouping selection. */
        FOLDER("Nach Ordner", List.of("folder")),
        /** Type option in the grouping selection. */
        TYPE("Nach Dateityp", List.of("type"));

        /** Human-readable label presented in the interface. */
        private final String label;
        /** Ordered grid column definitions. */
        final List<String> columns;

        /**
         * Initializes the grouping for folder tab with the supplied label.
         *
         * @param label human-readable label presented in the interface
         * @param columns ordered grid column definitions
         */
        Grouping(String label, List<String> columns) {
            this.label = label;
            this.columns = columns;
        }

        /**
         * Finds the grouping option that matches the ordered column identifiers.
         *
         * @param columns ordered grid column definitions
         * @return grid column used to group related rows
         */
        static Grouping of(List<String> columns) {
            for (var grouping : values()) {
                if (grouping.columns.equals(columns)) return grouping;
            }
            return null;
        }

        /** {@inheritDoc} */
        @Override public String toString() { return label; }
    }

    /** Host that supplies folder rows, selection and view lifecycle callbacks. */
    interface Owner {
        /**
         * Exposes the selected folder row as an observable value.
         *
         * @return the selected folder row as an observable value
         */
        ReadOnlyObjectProperty<Row> selection();
        /**
         * Exposes the folder rows currently available to the view.
         *
         * @return observable ordered rows currently exposed by the folder model
         */
        ObservableList<Row> rows();
        /**
         * Attaches the loaded FXML controls to their owning folder view.
         *
         * @param form loaded FXML form being connected to its model
         * @param state state captured for subsequent processing
         */
        void attach(FolderTab form, State state);
        /** Displays the locations corresponding to the current search result. */
        void showPlaces();
        /** Runs the folder search immediately with its current inputs. */
        void searchNow();
        /** Closes the find controls and returns to browsing. */
        void closeFind();
    }

    /**
     * Host and partial-inventory flag supplied when binding a folder tab.
     *
     * @param owner host exposing the folder rows, selection and actions
     * @param partial whether only a partial inventory is currently available
     */
    public record Input(Owner owner, ObservableBooleanValue partial) {}

    /** Initializes the folder controls and available grouping choices. */
    @FXML
    private void initialize() {
        find.addEventFilter(KeyEvent.KEY_PRESSED, searchKeys);
        view.getItems().setAll(View.values());
        grouping.getItems().setAll(Grouping.values());
        ArchiveIcons.LOCATION.install(places, "Zur Fundstelle …");
        ArchiveIcons.SAVE.install(saveProfile, "Anzeigeprofil speichern");
        ArchiveIcons.CLEAR.install(clearLayout, "Lokale Anzeigeänderungen zurücksetzen");
    }

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        state = (State) viewModel;
        var rows = state.owner.rows();
        source = new FolderGridSource(grid, rows);
        grid.setSource(source);
        rowChanges = rows.subscribe(grid::refresh);
        state.owner.attach(this, state);
    }

    /**
     * Reapplies the current filters and sort direction with the requested filename order.
     *
     * @param enabled whether to sort decimal counters numerically
     */
    void setNumeric(boolean enabled) {
        if (source.setNumeric(enabled)) grid.refresh();
    }

    /** Runs the folder search immediately with its current inputs. */
    @FXML
    private void searchNow() {
        state.owner.searchNow();
    }

    /** Closes the find controls and returns to browsing. */
    @FXML
    private void closeFind() {
        state.owner.closeFind();
    }

    /**
     * Dispatches keyboard actions from the search input.
     *
     * @param event JavaFX event delivered by the control
     */
    private void searchKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE) {
            closeFind();
            event.consume();
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        rowChanges.unsubscribe();
        if (find != null) {
            find.removeEventFilter(KeyEvent.KEY_PRESSED, searchKeys);
            find.setOnDismiss(null);
        }
        if (search != null) search.setOnAction(null);
    }

    /** View model exposing observable values and commands for folder tab. */
    @Accessors(fluent = true)
    public static final class State extends ViewModel {
        /** Observable search text bound by the folder tab view. */
        @Getter private final StringProperty searchTextProperty = new SimpleStringProperty("");
        /** Observable tags bound by the folder tab view. */
        @Getter private final StringProperty tagsProperty = new SimpleStringProperty("");
        /** Observable entire archive bound by the folder tab view. */
        @Getter private final BooleanProperty entireArchiveProperty = new SimpleBooleanProperty();
        /** Observable include deleted bound by the folder tab view. */
        @Getter private final BooleanProperty includeDeletedProperty = new SimpleBooleanProperty();
        /** Observable only disallowed bound by the folder tab view. */
        @Getter private final BooleanProperty onlyDisallowedProperty = new SimpleBooleanProperty();
        /** Observable find visible bound by the folder tab view. */
        @Getter private final BooleanProperty findVisibleProperty = new SimpleBooleanProperty();
        /** Observable searching used by folder tab. */
        @Getter private final BooleanProperty searching = new SimpleBooleanProperty();
        /** Observable view bound by the folder tab view. */
        @Getter private final ObjectProperty<View> viewProperty = new SimpleObjectProperty<>(View.FOLDERS);
        /** Observable grouping bound by the folder tab view. */
        @Getter private final ObjectProperty<Grouping> groupingProperty = new SimpleObjectProperty<>(Grouping.NONE);
        /** Observable view disabled bound by the folder tab view. */
        @Getter private final BooleanBinding viewDisabledProperty;
        /** Host providing the tab’s rows, selection, and search actions. */
        private final Owner owner;
        /** Command for the places action in folder tab. */
        private final Command places;
        /** Observable profile controls used by folder tab. */
        private final ObjectProperty<FolderViewControls> profileControls = new SimpleObjectProperty<>();
        /** Command for the save profile action in folder tab. */
        private final Command saveProfile = profileCommand(controls -> controls.saveProfile);
        /** Command for the clear layout action in folder tab. */
        private final Command clearLayout = profileCommand(controls -> controls.clearLayout);
        /** Command for the manage profiles action in folder tab. */
        private final Command manageProfiles = profileCommand(controls -> controls.manageProfiles);

        /**
         * Builds a command for the selected folder profile operation.
         *
         * @param select callback or choice controlling the current selection
         * @return a command for the selected folder profile operation
         */
        private Command profileCommand(Function<FolderViewControls, Command> select) {
            var command = profileControls.map(select);
            var available = command.flatMap(Command::getCanExecute).orElse(false);
            return new Command(BooleanExpression.booleanExpression(available),
                    () -> command.getValue().execute());
        }

        /**
         * Connects or releases the profile actions available to this folder tab.
         *
         * @param controls controls bound to the active view
         */
        void setProfileControls(FolderViewControls controls) { profileControls.set(controls); }

        /**
         * Exposes save profile to the folder tab caller.
         *
         * @return save profile
         */
        public Command getSaveProfile() { return saveProfile; }
        /**
         * Exposes clear layout to the folder tab caller.
         *
         * @return clear layout
         */
        public Command getClearLayout() { return clearLayout; }
        /**
         * Exposes manage profiles to the folder tab caller.
         *
         * @return manage profiles
         */
        public Command getManageProfiles() { return manageProfiles; }

        /**
         * Initializes the state for folder tab with the supplied input.
         *
         * @param input source text, stream or form data to consume
         */
        public State(Input input) {
            super(input);
            owner = input.owner();
            viewDisabledProperty = javafx.beans.binding.Bindings.createBooleanBinding(searching::get, searching);
            var selection = owner.selection();
            var canOpenPlace = Bindings.createBooleanBinding(() -> {
                var row = selection.get();
                return row != null && row.entry() != null;
            }, selection);
            places = new Command(canOpenPlace, owner::showPlaces);
        }

        /**
         * Exposes places to the folder tab caller.
         *
         * @return document locations for search matches
         */
        public Command getPlaces() {
            return places;
        }
    }
}
