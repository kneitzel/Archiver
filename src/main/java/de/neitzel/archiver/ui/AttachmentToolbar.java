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

/** Binds attachment opening and export actions to the current message selection. */
@Singleton
@ViewModelClass(AttachmentToolbar.State.class)
public final class AttachmentToolbar implements AutoCloseable {

    /** Creates an instance of {@code AttachmentToolbar}. */
    public AttachmentToolbar() {}

    /** Localized strings used by the attachment toolbar. */
    private static final Messages TEXTS = MailLanguage.LANGUAGES.forClass(MessagePane.class);

    /** FXML button for open in the attachment toolbar view. */
    @FXML Button open;
    /** FXML button for save in the attachment toolbar view. */
    @FXML private Button save;

    /** Installs accessible icons for the attachment open and save commands. */
    @FXML
    private void initialize() {
        ArchiveIcons.VIEW.install(open, TEXTS.text("attachment.open"));
        ArchiveIcons.SAVE.install(save, TEXTS.text("attachment.save"));
        open.getTooltip().textProperty().bind(Bindings.concat(
                open.accessibleTextProperty(), " · ", TEXTS.observable("attachment.formats")));
        save.getTooltip().textProperty().bind(save.accessibleTextProperty());
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        if (open != null && open.getTooltip() != null) open.getTooltip().textProperty().unbind();
        if (save != null && save.getTooltip() != null) save.getTooltip().textProperty().unbind();
    }

    /**
     * Observable attachment selection and the commands for opening or exporting it.
     *
     * @param selection items targeted by the command
     * @param open command to open the selected item
     * @param save callback to persist the accepted change
     */
    record Actions(ObservableObjectValue<Attachment> selection, Consumer<Attachment> open, Consumer<Attachment> save) {}

    /** View model exposing observable values and commands for attachment toolbar. */
    @Getter
    public static final class State extends ViewModel {
        /** Command for the open action in attachment toolbar. */
        private final Command open;
        /** Command for the save action in attachment toolbar. */
        private final Command save;

        /**
         * Initializes the state for attachment toolbar with the supplied actions.
         *
         * @param actions callbacks invoked for the available user commands
         */
        State(Actions actions) {
            super(actions);
            var selection = actions.selection();
            open = new Command(Bindings.createBooleanBinding(() -> {
                var selected = selection.getValue();
                return selected != null && selected.viewerExtension().isPresent();
            }, selection), () -> actions.open().accept(selection.getValue()));
            save = new Command(Bindings.isNotNull(selection), () -> actions.save().accept(selection.getValue()));
        }

        /**
         * Exposes observable open text for bindings in attachment toolbar.
         *
         * @return the observable open text used by the view
         */
        public ObservableValue<String> openTextProperty() {
            return TEXTS.observable("attachment.open");
        }

        /**
         * Exposes observable save text for bindings in attachment toolbar.
         *
         * @return the observable save text used by the view
         */
        public ObservableValue<String> saveTextProperty() {
            return TEXTS.observable("attachment.save");
        }
    }
}
