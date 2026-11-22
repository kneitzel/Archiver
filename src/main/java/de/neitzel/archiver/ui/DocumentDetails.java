package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.fx.control.AutoCompleteTextField;
import de.neitzel.fx.control.TagChip;
import java.util.Collection;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.geometry.Insets;
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

final class DocumentDetails extends TabPane {
    @FunctionalInterface
    interface TagChange {
        void apply(DocumentDetails editor, String tag, boolean add);
    }

    private final LocalArchive archive;
    private final FlowPane tags = new FlowPane(6, 5);
    private final AutoCompleteTextField input = new AutoCompleteTextField();
    private final Label path = new Label();
    private final Label state = new Label();
    private final SimpleBooleanProperty editable = new SimpleBooleanProperty();
    private final TagChange changeTag;
    private Entry entry;

    DocumentDetails(LocalArchive archive, Entry entry, ObservableBooleanValue busy,
                    TagChange changeTag) {
        this.archive = archive;
        this.entry = entry;
        this.changeTag = changeTag;
        setId("document-details");
        setSide(Side.BOTTOM);
        setTabClosingPolicy(TabClosingPolicy.UNAVAILABLE);

        input.setPromptText("Tag eingeben");
        input.setAccessibleText("Neuen Tag eingeben");
        var add = new Button("Hinzufügen");
        add.disableProperty().bind(editable.not().or(busy).or(input.textProperty().isEmpty()));
        add.setOnAction(event -> addTag());
        input.setOnAction(event -> {
            if (!add.isDisabled()) addTag();
        });
        input.disableProperty().bind(editable.not().or(busy));

        var scroll = new ScrollPane(tags);
        scroll.setFitToWidth(true);
        scroll.setMaxHeight(72);
        scroll.setVisible(false);
        scroll.managedProperty().bind(scroll.visibleProperty());
        tags.getChildren().addListener((javafx.collections.ListChangeListener<javafx.scene.Node>)
                change -> scroll.setVisible(!tags.getChildren().isEmpty()));
        var row = new HBox(6, input, add);
        HBox.setHgrow(input, Priority.ALWAYS);
        var tagContent = new VBox(5, scroll, row);
        tagContent.setPadding(new Insets(6, 10, 4, 10));
        var fileContent = new VBox(4, path, state);
        fileContent.setPadding(new Insets(6, 10, 4, 10));
        path.setWrapText(true);
        state.setWrapText(true);
        getTabs().setAll(new Tab("Tags", tagContent), new Tab("Datei", fileContent));
    }

    LocalArchive archive() {
        return archive;
    }

    Entry entry() {
        return entry;
    }

    void update(Entry current, Collection<String> known, boolean canEdit, ObservableBooleanValue busy) {
        if (current != null) entry = current;
        editable.set(current != null && canEdit);
        path.setText(entry.path());
        String format = entry.allowed() ? "Dateiformat im Ordner erlaubt" : LocalArchive.DISALLOWED_FORMAT;
        state.setText(format + (entry.searchStatus().isBlank() ? "" : " · " + entry.searchStatus()));
        tags.getChildren().setAll(entry.tags().stream().map(tag -> {
            var chip = new TagChip(tag);
            chip.removableProperty().bind(editable);
            chip.disableProperty().bind(busy);
            chip.setOnRemove(event -> changeTag.apply(this, tag, false));
            return chip;
        }).toList());
        input.getSuggestions().setAll(known.stream()
                .filter(tag -> entry.tags().stream().noneMatch(tag::equalsIgnoreCase)).toList());
    }

    void clearInput() {
        input.clear();
        Platform.runLater(() -> {
            var scene = input.getScene();
            if (!input.isDisabled() && scene != null && scene.getWindow() != null && scene.getWindow().isFocused()) {
                input.requestFocus();
            }
        });
    }

    private void addTag() {
        var text = input.getText().strip();
        if (!text.isEmpty()) changeTag.apply(this, text, true);
    }
}
