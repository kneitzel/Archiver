package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.fxml.FXML;
import javafx.scene.layout.StackPane;
import lombok.Getter;
import lombok.experimental.Accessors;

/** One assigned tag in the active document's repeat. */
@Singleton
@ViewModelClass(DocumentTag.State.class)
public final class DocumentTag extends StackPane {

    /** Creates an instance of {@code DocumentTag}. */
    public DocumentTag() {}

    /** Observable model bound by the document tag view. */
    @Getter @Accessors(fluent = true)
    private final ObjectProperty<Model> modelProperty = new SimpleObjectProperty<>(this, "model");

    /**
     * One assigned tag with observable editing permissions and its removal action.
     *
     * @param text text to parse, index or display
     * @param editable whether changes to the selected entry are allowed
     * @param busy observable flag blocking conflicting actions while work is running
     * @param remove callback or selection for removing the item
     */
    public record Model(String text, ObservableBooleanValue editable, ObservableBooleanValue busy,
                        Runnable remove) {}

    /** Runs the removal action bound to this tag. */
    @FXML
    private void removeTag() {
        var tag = modelProperty.get();
        if (tag != null && tag.editable().get() && !tag.busy().get()) tag.remove().run();
    }

    /** View model exposing observable values and commands for document tag. */
    public static final class State extends ViewModel {
        /** Label to assign, find or remove. */
        private final Model tag;
        /** Observable text bound by the document tag view. */
        @Getter @Accessors(fluent = true) private final ReadOnlyStringProperty textProperty;

        /**
         * Initializes the state for document tag with the supplied tag.
         *
         * @param tag label to assign, find or remove
         */
        public State(Model tag) {
            super(tag);
            this.tag = tag;
            textProperty = new ReadOnlyStringWrapper(tag.text()).getReadOnlyProperty();
        }

        /**
         * Exposes observable removable for bindings in document tag.
         *
         * @return the observable removable used by the view
         */
        public ObservableBooleanValue removableProperty() { return tag.editable(); }
        /**
         * Exposes observable busy for bindings in document tag.
         *
         * @return the observable busy used by the view
         */
        public ObservableBooleanValue busyProperty() { return tag.busy(); }
    }
}
