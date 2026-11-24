package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.fx.control.TagChip;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyListProperty;
import javafx.beans.property.ReadOnlyListWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.layout.FlowPane;
import lombok.Getter;
import lombok.experimental.Accessors;

@Singleton
@ViewModelClass(DocumentDetailsForm.State.class)
public final class DocumentDetailsForm implements HasViewModel, AutoCloseable {
    @FXML private Button add;
    @FXML private FlowPane tags;
    private State state;

    private final ChangeListener<Entry> entryChanged = (obs, before, after) -> showTags(after);

    @Override
    public void setViewModel(ViewModel viewModel) {
        state = (State) viewModel;
        ArchiveIcons.ADD.install(add, "Tag hinzufügen");
        state.entryProperty().addListener(entryChanged);
        showTags(state.entryProperty().get());
    }

    @FXML
    private void addTag() {
        state.getAddTag().execute();
    }

    private void showTags(Entry entry) {
        clearTags();
        tags.getChildren().setAll(entry.tags().stream().map(tag -> {
            var chip = new TagChip(tag);
            chip.removableProperty().bind(state.editableProperty());
            chip.disableProperty().bind(state.model.busy());
            chip.setOnRemove(event -> {
                if (!state.editBlockedProperty().get()) state.model.changeTag().accept(tag, false);
            });
            return chip;
        }).toList());
    }

    private void clearTags() {
        tags.getChildren().stream().map(TagChip.class::cast).forEach(chip -> {
            chip.removableProperty().unbind();
            chip.disableProperty().unbind();
            chip.setOnRemove(null);
        });
        tags.getChildren().clear();
    }

    @Override
    public void close() {
        if (state == null) return;
        state.entryProperty().removeListener(entryChanged);
        clearTags();
    }

    record Model(Entry entry, ObservableBooleanValue busy, BiConsumer<String, Boolean> changeTag) {}

    @Accessors(fluent = true)
    public static final class State extends ViewModel {
        private final Model model;
        @Getter private final ObjectProperty<Entry> entryProperty;
        @Getter private final StringProperty tagProperty = new SimpleStringProperty("");
        @Getter private final BooleanProperty editableProperty = new SimpleBooleanProperty();
        private final ReadOnlyListWrapper<String> suggestions = new ReadOnlyListWrapper<>();
        private final ObjectProperty<List<String>> knownTags = new SimpleObjectProperty<>(List.of());
        @Getter private final BooleanBinding editBlockedProperty;
        private final Command addTag;

        State(Model model) {
            super(model);
            this.model = model;
            entryProperty = new SimpleObjectProperty<>(model.entry());
            suggestions.bind(Bindings.createObjectBinding(() -> {
                var assigned = entryProperty.get().tags();
                return FXCollections.observableArrayList(knownTags.get().stream()
                        .filter(tag -> assigned.stream().noneMatch(tag::equalsIgnoreCase)).toList());
            }, entryProperty, knownTags));
            editBlockedProperty = editableProperty.not().or(model.busy());
            var filled = Bindings.createBooleanBinding(
                    () -> !tagProperty.get().isBlank(), tagProperty);
            addTag = new Command(editBlockedProperty.not().and(filled),
                    () -> model.changeTag().accept(tagProperty.get().strip(), true));
        }

        public ReadOnlyListProperty<String> suggestionsProperty() { return suggestions.getReadOnlyProperty(); }

        void updateSuggestions(Collection<String> known) { knownTags.set(List.copyOf(known)); }

        public Command getAddTag() {
            return addTag;
        }

        public ObservableValue<String> pathProperty() {
            return entryProperty.map(LocalArchive::originalPath);
        }

        public ObservableValue<String> fileStateProperty() {
            return entryProperty.map(entry -> {
                var format = entry.allowed() ? "Dateiformat im Ordner erlaubt" : LocalArchive.DISALLOWED_FORMAT;
                return format + (entry.searchStatus().isBlank() ? "" : " · " + entry.searchStatus());
            });
        }
    }
}
