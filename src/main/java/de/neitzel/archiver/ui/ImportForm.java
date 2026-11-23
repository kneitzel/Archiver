package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelClass;
import de.neitzel.injection.ApplicationContext;
import jakarta.inject.Singleton;
import java.util.List;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import lombok.Getter;
import lombok.experimental.Accessors;

/** Lays out the dialog controls and connects them to one import draft. */
@Singleton
@ViewModelClass(ImportForm.ViewProperties.class)
public final class ImportForm {
    @FXML private GridPane form;
    @FXML private ComboBox<Folder> folders;
    @FXML private CheckBox suggestion;
    @FXML private Label target;
    @FXML private TextField name;
    @FXML private Button useFreeName;
    @FXML private TextField tags;
    @FXML private Label status;

    static Parent load(Draft draft, List<Folder> availableFolders) {
        var context = new ApplicationContext(ImportForm.class);
        var view = ViewLoader.load(ImportForm.class.getResource("ImportForm.fxml"), draft, context);
        var controller = context.getComponent(ImportForm.class);
        controller.configure(availableFolders, draft);
        return view.getRoot();
    }

    static Parent build(Draft draft, List<Folder> availableFolders) {
        var controller = new ImportForm();
        controller.form = new GridPane();
        controller.folders = new ComboBox<>();
        controller.suggestion = new CheckBox("Unterordnervorschlag aus Namensregeln anwenden");
        controller.target = new Label();
        controller.name = new TextField();
        controller.useFreeName = new Button("Freien Namen übernehmen");
        controller.tags = new TextField();
        controller.status = new Label();
        controller.form.setPadding(new Insets(8));
        controller.form.setHgap(12);
        controller.form.setVgap(9);
        controller.form.addRow(0, new Label("Ordner"), controller.folders);
        controller.form.add(controller.suggestion, 1, 1);
        controller.form.addRow(2, new Label("Endgültiges Ziel"), controller.target);
        controller.form.addRow(3, new Label("Dateiname"), controller.name);
        controller.form.add(controller.useFreeName, 1, 4);
        controller.form.addRow(5, new Label("Tags"), controller.tags);
        controller.form.add(controller.status, 1, 6);
        GridPane.setHgrow(controller.folders, Priority.ALWAYS);
        controller.form.setMinWidth(560);
        controller.tags.setPromptText("Tags, durch Kommas getrennt");
        controller.status.setWrapText(true);
        controller.status.setMaxWidth(455);
        controller.configure(availableFolders, draft);
        controller.folders.valueProperty().bindBidirectional(draft.folderProperty());
        controller.suggestion.selectedProperty().bindBidirectional(draft.suggestionProperty());
        controller.name.textProperty().bindBidirectional(draft.nameProperty());
        controller.tags.textProperty().bindBidirectional(draft.tagsProperty());
        controller.target.textProperty().bind(draft.targetProperty());
        controller.status.textProperty().bind(draft.statusProperty());
        controller.useFreeName.visibleProperty().bind(draft.freeNameVisibleProperty());
        controller.useFreeName.managedProperty().bind(draft.freeNameVisibleProperty());
        controller.form.disableProperty().bind(draft.busyProperty());
        return controller.form;
    }

    private void configure(List<Folder> availableFolders, Draft draft) {
        ImportDialog.configureFolderPicker(folders, availableFolders);
        useFreeName.setOnAction(event -> {
            if (draft.freeName != null) {
                draft.nameProperty().set(draft.freeName);
            }
        });
    }

    @Getter
    @Accessors(fluent = true)
    static final class Draft {
        private final ObjectProperty<Folder> folderProperty = new SimpleObjectProperty<>();
        private final BooleanProperty suggestionProperty = new SimpleBooleanProperty(true);
        private final StringProperty nameProperty = new SimpleStringProperty("");
        private final StringProperty tagsProperty = new SimpleStringProperty("");
        private final StringProperty targetProperty = new SimpleStringProperty("");
        private final StringProperty statusProperty = new SimpleStringProperty("");
        private final BooleanProperty freeNameVisibleProperty = new SimpleBooleanProperty();
        private final BooleanProperty busyProperty = new SimpleBooleanProperty();
        private String freeName;

        void offerFreeName(String value) {
            freeName = value;
            freeNameVisibleProperty.set(value != null);
        }
    }

    /** Supplies the draft's typed properties through the 1.0.3 replacement ViewModel contract. */
    public static final class ViewProperties {
        private final Draft draft;

        ViewProperties(Draft draft) {
            this.draft = draft;
        }

        public ObjectProperty<Folder> folderProperty() { return draft.folderProperty(); }
        public BooleanProperty suggestionProperty() { return draft.suggestionProperty(); }
        public StringProperty nameProperty() { return draft.nameProperty(); }
        public StringProperty tagsProperty() { return draft.tagsProperty(); }
        public StringProperty targetProperty() { return draft.targetProperty(); }
        public StringProperty statusProperty() { return draft.statusProperty(); }
        public BooleanProperty freeNameVisibleProperty() { return draft.freeNameVisibleProperty(); }
        public BooleanProperty busyProperty() { return draft.busyProperty(); }
    }
}
