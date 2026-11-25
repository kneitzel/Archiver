package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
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
import javafx.beans.property.ListProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyListProperty;
import javafx.beans.property.ReadOnlyListWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleListProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import lombok.Getter;
import lombok.experimental.Accessors;

@Singleton
@ViewModelClass(DocumentDetailsForm.State.class)
public final class DocumentDetailsForm implements HasViewModel {
    @FXML private Button add;
    @Getter(lombok.AccessLevel.PACKAGE) private State state;

    @Override
    public void setViewModel(ViewModel viewModel) {
        state = (State) viewModel;
        ArchiveIcons.ADD.install(add, "Tag hinzufügen");
    }

    @FXML
    private void addTag() {
        state.getAddTag().execute();
    }

    record Model(Entry entry, ObservableBooleanValue busy, BiConsumer<String, Boolean> changeTag) {}

    @Accessors(fluent = true)
    public static final class State extends ViewModel {
        @Getter private final ObjectProperty<Entry> entryProperty;
        @Getter private final StringProperty tagProperty = new SimpleStringProperty("");
        @Getter private final BooleanProperty editableProperty = new SimpleBooleanProperty();
        private final ReadOnlyListWrapper<String> suggestions = new ReadOnlyListWrapper<>();
        private final ObjectProperty<List<String>> knownTags = new SimpleObjectProperty<>(List.of());
        @Getter private final BooleanBinding editBlockedProperty;
        @Getter private final ListProperty<DocumentTag.Model> chipsProperty =
                new SimpleListProperty<>(FXCollections.observableArrayList());
        private final Command addTag;

        State(Model model) {
            super(model);
            entryProperty = new SimpleObjectProperty<>(model.entry());
            suggestions.bind(Bindings.createObjectBinding(() -> {
                var assigned = entryProperty.get().tags();
                return FXCollections.observableArrayList(knownTags.get().stream()
                        .filter(tag -> assigned.stream().noneMatch(tag::equalsIgnoreCase)).toList());
            }, entryProperty, knownTags));
            editBlockedProperty = editableProperty.not().or(model.busy());
            refreshChips(model, model.entry());
            entryProperty.addListener((observable, previous, current) -> {
                if (!previous.id().equals(current.id()) || !previous.tags().equals(current.tags())) {
                    refreshChips(model, current);
                }
            });
            var filled = Bindings.createBooleanBinding(
                    () -> !tagProperty.get().isBlank(), tagProperty);
            addTag = new Command(editBlockedProperty.not().and(filled),
                    () -> model.changeTag().accept(tagProperty.get().strip(), true));
        }

        private void refreshChips(Model model, Entry entry) {
            String documentId = entry.id();
            chipsProperty.setAll(entry.tags().stream().map(tag ->
                    new DocumentTag.Model(tag, editableProperty, model.busy(), () -> {
                        var current = entryProperty.get();
                        if (documentId.equals(current.id()) && current.tags().contains(tag) && !editBlockedProperty.get()) {
                            model.changeTag().accept(tag, false);
                        }
                    })).toList());
        }

        public ReadOnlyListProperty<String> suggestionsProperty() { return suggestions.getReadOnlyProperty(); }

        void update(Entry current, Collection<String> known, boolean canEdit) {
            if (current != null) entryProperty.set(current);
            editableProperty.set(current != null && canEdit);
            knownTags.set(List.copyOf(known));
        }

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
