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
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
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
        input.setPrefColumnCount(12);
        input.setMinWidth(100);
        input.setMaxWidth(160);
        var add = new Button("+");
        add.setAccessibleText("Tag hinzufügen");
        add.setTooltip(new Tooltip("Tag hinzufügen"));
        add.setStyle("-fx-text-fill: #16803c; -fx-font-weight: bold; -fx-font-size: 18px; -fx-padding: 0;");
        add.setMinSize(28, 28);
        add.setPrefSize(28, 28);
        add.setMaxSize(28, 28);
        add.disableProperty().bind(editable.not().or(busy).or(input.textProperty().isEmpty()));
        add.setOnAction(event -> addTag());
        input.setOnAction(event -> {
            if (!add.isDisabled()) addTag();
        });
        input.disableProperty().bind(editable.not().or(busy));

        var scroll = new ScrollPane(tags);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setPrefViewportHeight(34);
        scroll.setMinHeight(38);
        scroll.setMaxHeight(72);
        scroll.setMinWidth(0);
        var tagContent = new HBox(6, input, add, scroll);
        tagContent.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(scroll, Priority.ALWAYS);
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
        path.setText(LocalArchive.originalPath(entry));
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
