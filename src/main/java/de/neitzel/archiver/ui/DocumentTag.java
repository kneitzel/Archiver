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
    @Getter @Accessors(fluent = true)
    private final ObjectProperty<Model> modelProperty = new SimpleObjectProperty<>(this, "model");

    public record Model(String text, ObservableBooleanValue editable, ObservableBooleanValue busy,
                        Runnable remove) {}

    @FXML
    private void removeTag() {
        var tag = modelProperty.get();
        if (tag != null && tag.editable().get() && !tag.busy().get()) tag.remove().run();
    }

    public static final class State extends ViewModel {
        private final Model tag;
        @Getter @Accessors(fluent = true) private final ReadOnlyStringProperty textProperty;

        public State(Model tag) {
            super(tag);
            this.tag = tag;
            textProperty = new ReadOnlyStringWrapper(tag.text()).getReadOnlyProperty();
        }

        public ObservableBooleanValue removableProperty() { return tag.editable(); }
        public ObservableBooleanValue busyProperty() { return tag.busy(); }
    }
}
