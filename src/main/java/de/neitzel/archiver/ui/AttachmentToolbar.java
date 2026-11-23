package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.MessageReader.Attachment;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.i18n.Messages;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableObjectValue;
import javafx.beans.value.ObservableValue;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import lombok.Getter;

@Singleton
@ViewModelClass(AttachmentToolbar.State.class)
public final class AttachmentToolbar implements AutoCloseable {
    private static final Messages TEXTS = MailLanguage.LANGUAGES.forClass(MessagePane.class);

    @FXML private Button open;
    @FXML private Button save;

    @FXML
    private void initialize() {
        ArchiveIcons.VIEW.install(open, TEXTS.text("attachment.open"));
        ArchiveIcons.SAVE.install(save, TEXTS.text("attachment.save"));
        open.getTooltip().textProperty().bind(Bindings.concat(
                open.accessibleTextProperty(), " · ", TEXTS.observable("attachment.formats")));
        save.getTooltip().textProperty().bind(save.accessibleTextProperty());
    }

    @Override
    public void close() {
        if (open != null && open.getTooltip() != null) open.getTooltip().textProperty().unbind();
        if (save != null && save.getTooltip() != null) save.getTooltip().textProperty().unbind();
    }

    record Actions(ObservableObjectValue<Attachment> selection, Consumer<Attachment> open, Consumer<Attachment> save) {}

    @Getter
    public static final class State extends ViewModel {
        private final Command open;
        private final Command save;

        State(Actions actions) {
            super(actions);
            var selection = actions.selection();
            open = new Command(Bindings.createBooleanBinding(() -> {
                var selected = selection.getValue();
                return selected != null && selected.viewerExtension().isPresent();
            }, selection), () -> actions.open().accept(selection.getValue()));
            save = new Command(Bindings.isNotNull(selection), () -> actions.save().accept(selection.getValue()));
        }

        public ObservableValue<String> openTextProperty() {
            return TEXTS.observable("attachment.open");
        }

        public ObservableValue<String> saveTextProperty() {
            return TEXTS.observable("attachment.save");
        }
    }
}
