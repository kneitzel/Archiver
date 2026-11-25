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
import javafx.beans.property.ReadOnlyObjectWrapper;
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
    @FXML private ChoiceBox<View> view;
    @FXML private ChoiceBox<Grouping> grouping;
    @FXML private Button places;
    @FXML private ToolBarPane find;
    private final EventHandler<KeyEvent> searchKeys = this::searchKeyPressed;
    @FXML TextField search;
    @FXML DataGrid<String, Row> grid;
    @FXML ComboBox<String> profiles;
    @FXML Button saveProfile;
    @FXML Button clearLayout;
    @FXML Button manageProfiles;
    private State state;

    enum View {
        FOLDERS("Ordner anzeigen"), RECURSIVE("Dateien rekursiv anzeigen");

        private final String label;

        View(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    enum Grouping {
        NONE("Keine Gruppierung", List.of()),
        FOLDER("Nach Ordner", List.of("folder")),
        TYPE("Nach Dateityp", List.of("type"));

        private final String label;
        final List<String> columns;

        Grouping(String label, List<String> columns) {
            this.label = label;
            this.columns = columns;
        }

        static Grouping of(List<String> columns) {
            for (var grouping : values()) {
                if (grouping.columns.equals(columns)) return grouping;
            }
            return null;
        }

        @Override public String toString() { return label; }
    }

    interface Owner {
        ReadOnlyObjectProperty<Row> selection();
        ObservableList<Row> rows();
        void attach(FolderTab form, State state);
        void showPlaces();
        void searchNow();
        void closeFind();
    }

    public record Input(Owner owner, ObservableBooleanValue partial) {}

    @FXML
    private void initialize() {
        find.addEventFilter(KeyEvent.KEY_PRESSED, searchKeys);
        view.getItems().setAll(View.values());
        grouping.getItems().setAll(Grouping.values());
        ArchiveIcons.LOCATION.install(places, "Zur Fundstelle …");
        ArchiveIcons.SAVE.install(saveProfile, "Anzeigeprofil speichern");
        ArchiveIcons.CLEAR.install(clearLayout, "Lokale Anzeigeänderungen zurücksetzen");
    }

    @Override
    public void setViewModel(ViewModel viewModel) {
        state = (State) viewModel;
        state.owner.attach(this, state);
    }

    @FXML
    private void searchNow() {
        state.owner.searchNow();
    }

    @FXML
    private void closeFind() {
        state.owner.closeFind();
    }

    private void searchKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE) {
            closeFind();
            event.consume();
        }
    }

    @Override
    public void close() {
        if (find != null) {
            find.removeEventFilter(KeyEvent.KEY_PRESSED, searchKeys);
            find.setOnDismiss(null);
        }
        if (search != null) search.setOnAction(null);
    }

    @Accessors(fluent = true)
    public static final class State extends ViewModel {
        @Getter private final StringProperty searchTextProperty = new SimpleStringProperty("");
        @Getter private final StringProperty tagsProperty = new SimpleStringProperty("");
        @Getter private final BooleanProperty entireArchiveProperty = new SimpleBooleanProperty();
        @Getter private final BooleanProperty includeDeletedProperty = new SimpleBooleanProperty();
        @Getter private final BooleanProperty onlyDisallowedProperty = new SimpleBooleanProperty();
        @Getter private final BooleanProperty findVisibleProperty = new SimpleBooleanProperty();
        @Getter private final BooleanProperty searching = new SimpleBooleanProperty();
        @Getter private final ObjectProperty<View> viewProperty = new SimpleObjectProperty<>(View.FOLDERS);
        @Getter private final ObjectProperty<Grouping> groupingProperty = new SimpleObjectProperty<>(Grouping.NONE);
        @Getter private final BooleanBinding viewDisabledProperty;
        private final Owner owner;
        private final ReadOnlyObjectWrapper<ObservableList<Row>> rows;

        public ReadOnlyObjectProperty<ObservableList<Row>> rowsProperty() { return rows.getReadOnlyProperty(); }
        private final Command places;
        private final ObjectProperty<FolderViewControls> profileControls = new SimpleObjectProperty<>();
        private final Command saveProfile = profileCommand(controls -> controls.saveProfile);
        private final Command clearLayout = profileCommand(controls -> controls.clearLayout);
        private final Command manageProfiles = profileCommand(controls -> controls.manageProfiles);

        private Command profileCommand(Function<FolderViewControls, Command> select) {
            var command = profileControls.map(select);
            var available = command.flatMap(Command::getCanExecute).orElse(false);
            return new Command(BooleanExpression.booleanExpression(available),
                    () -> command.getValue().execute());
        }

        void setProfileControls(FolderViewControls controls) { profileControls.set(controls); }

        public Command getSaveProfile() { return saveProfile; }
        public Command getClearLayout() { return clearLayout; }
        public Command getManageProfiles() { return manageProfiles; }

        public State(Input input) {
            super(input);
            owner = input.owner();
            rows = new ReadOnlyObjectWrapper<>(owner.rows());
            viewDisabledProperty = searching.or(input.partial());
            var selection = owner.selection();
            var canOpenPlace = Bindings.createBooleanBinding(() -> {
                var row = selection.get();
                return row != null && row.entry() != null;
            }, selection);
            places = new Command(canOpenPlace, owner::showPlaces);
        }

        public Command getPlaces() {
            return places;
        }
    }
}
