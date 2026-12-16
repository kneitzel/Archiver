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

/** Connects the document details fields and tag actions to their view model. */
@Singleton
@ViewModelClass(DocumentDetailsForm.State.class)
public final class DocumentDetailsForm implements HasViewModel {

    /** Creates an instance of {@code DocumentDetailsForm}. */
    public DocumentDetailsForm() {}

    /** FXML button for add in the document details form view. */
    @FXML private Button add;
    /** State captured for subsequent processing. */
    @Getter(lombok.AccessLevel.PACKAGE) private State state;

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        state = (State) viewModel;
        ArchiveIcons.ADD.install(add, "Tag hinzufügen");
    }

    /** Executes the command to assign the entered label to the active document. */
    @FXML
    private void addTag() {
        state.getAddTag().execute();
    }

    /**
     * Selected archive entry, busy state and callback for applying tag changes.
     *
     * @param entry archive entry to inspect or modify
     * @param busy observable flag blocking conflicting actions while work is running
     * @param changeTag callback that adds or removes an assigned tag
     */
    record Model(Entry entry, ObservableBooleanValue busy, BiConsumer<String, Boolean> changeTag) {}

    /** View model exposing observable values and commands for document details form. */
    @Accessors(fluent = true)
    public static final class State extends ViewModel {
        /** Observable entry bound by the document details form view. */
        @Getter private final ObjectProperty<Entry> entryProperty;
        /** Observable tag bound by the document details form view. */
        @Getter private final StringProperty tagProperty = new SimpleStringProperty("");
        /** Observable editable bound by the document details form view. */
        @Getter private final BooleanProperty editableProperty = new SimpleBooleanProperty();
        /** Unassigned known tags offered by the autocomplete input for the selected document. */
        private final ReadOnlyListWrapper<String> tagSuggestions = new ReadOnlyListWrapper<>();
        /** Observable known tags used by document details form. */
        private final ObjectProperty<List<String>> knownTags = new SimpleObjectProperty<>(List.of());
        /** Observable edit blocked bound by the document details form view. */
        @Getter private final BooleanBinding editBlockedProperty;
        /** Observable chips bound by the document details form view. */
        @Getter private final ListProperty<DocumentTag.Model> chipsProperty =
                new SimpleListProperty<>(FXCollections.observableArrayList());
        /** Whether the compact editor needs space for assigned tags. */
        @Getter private final BooleanBinding hasTagsProperty = chipsProperty.emptyProperty().not();
        /** Command that assigns the entered label to the current document when editing is available. */
        @Getter
        @Accessors(fluent = false)
        private final Command addTag;

        /**
         * Initializes the state for document details form with the supplied model.
         *
         * @param model bound input model for this view
         */
        State(Model model) {
            super(model);
            entryProperty = new SimpleObjectProperty<>(model.entry());
            tagSuggestions.bind(Bindings.createObjectBinding(() -> {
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

        /**
         * Rebuilds visible tag controls for the currently selected document.
         *
         * @param model bound input model for this view
         * @param entry archive entry to inspect or modify
         */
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

        /**
         * Exposes observable suggestions for bindings in document details form.
         *
         * @return the observable suggestions used by the view
         */
        public ReadOnlyListProperty<String> suggestionsProperty() { return tagSuggestions.getReadOnlyProperty(); }

        /**
         * Refreshes the selected document, suggested labels and editing availability.
         *
         * @param current state or entry presently selected
         * @param known values already registered in the catalog or model
         * @param canEdit whether tag changes are permitted when the current document is present
         */
        void update(Entry current, Collection<String> known, boolean canEdit) {
            if (current != null) entryProperty.set(current);
            editableProperty.set(current != null && canEdit);
            knownTags.set(List.copyOf(known));
        }

        /**
         * Exposes observable path for bindings in document details form.
         *
         * @return the observable path used by the view
         */
        public ObservableValue<String> pathProperty() {
            return entryProperty.map(LocalArchive::originalPath);
        }

        /**
         * Exposes observable file state for bindings in document details form.
         *
         * @return the observable file state used by the view
         */
        public ObservableValue<String> fileStateProperty() {
            return entryProperty.map(entry -> {
                var format = entry.allowed() ? "Dateiformat im Ordner erlaubt" : LocalArchive.DISALLOWED_FORMAT;
                if (entry.provisional()) return "Vorschau · Identität noch nicht bestätigt";
                return format + (entry.searchStatus().isBlank() ? "" : " · " + entry.searchStatus());
            });
        }
    }
}
