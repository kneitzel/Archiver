package de.neitzel.archiver.ui;

import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.i18n.Messages;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import com.github.javakeyring.Keyring;

import de.neitzel.archiver.archive.ArchiveDatabase;

import javafx.scene.control.*;
import javafx.stage.Window;

import java.util.*;

/** Collects connection details and returns the selected credentials when the dialog is accepted. */
final class ConnectionDialog {

    /** Creates an instance of {@code ConnectionDialog}. */
    ConnectionDialog() {}

    /** Localized strings used by the connection dialog. */
    private static final Messages TEXTS = MailLanguage.LANGUAGES.forClass(ConnectionDialog.class);

    /** Controllers used by connection dialog. */
    private static final ApplicationContext CONTROLLERS = controllers();

    /**
     * Registers the controllers needed to construct the FXML view.
     *
     * @return application context used to resolve the view and its dependencies
     */
    private static ApplicationContext controllers() {
        var context = new ApplicationContext(ConnectionForm.class);
        context.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
        return context;
    }

    /**
     * Accepted connection profile, authentication secret and credential-storage choice.
     *
     * @param profile server settings and synchronization scope for the account
     * @param secret credential used to authenticate the connection
     * @param remember whether the credential or selection should be persisted
     */
    record Login(ArchiveDatabase.Profile profile, String secret, boolean remember) {
        /** {@inheritDoc} */
        @Override
        public String toString() {
            return profile.protocol();
        }

        /**
         * Obtains the credential associated with the selected account profile.
         *
         * @param source configured mail synchronization source and its profile
         * @return credential used to authenticate the connection
         * @throws Exception if the underlying operation cannot be completed
         */
        String credential(ArchiveDatabase.Source source) throws Exception {
            if (!secret.isEmpty() && !remember) return secret;
            // Bind credentials to the actual service identity even for a copied catalog.
            var key =
                    source.id()
                            + "-"
                            + UUID.nameUUIDFromBytes(
                                    (profile.protocol()
                                                    + "\n"
                                                    + profile.endpoint()
                                                    + "\n"
                                                    + profile.port()
                                                    + "\n"
                                                    + profile.user()
                                                    + "\n"
                                                    + profile.security())
                                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            try (var ring = Keyring.create()) {
                if (!secret.isEmpty()) ring.setPassword("de.neitzel.Archiver", key, secret);
                String value =
                        secret.isEmpty() ? ring.getPassword("de.neitzel.Archiver", key) : secret;
                if (value == null || value.isEmpty())
                    throw new IllegalArgumentException(TEXTS.text("validation.credentials"));
                return value;
            }
        }
    }

    /**
     * Collects credentials and confirmation for synchronization of a configured source.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param source configured mail synchronization source and its profile
     * @return matching entry when present
     */
    static Optional<Login> synchronize(Window owner, ArchiveDatabase.Source source) {
        return synchronize(owner, source, TEXTS.text("server.sync"), source.profile().days() == 0
                ? TEXTS.text("server.fetch") : TEXTS.text("server.delete"));
    }

    /**
     * Collects credentials and confirmation for synchronization of a configured source.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param source configured mail synchronization source and its profile
     * @param title window title of the synchronization dialog
     * @param action text of the button that confirms synchronization
     * @return accepted credentials and connection settings
     */
    static Optional<Login> synchronize(Window owner, ArchiveDatabase.Source source, String title, String action) {
        var profile = source.profile();
        var dialog = new Dialog<Login>();
        dialog.initOwner(owner);
        dialog.setTitle(title);
        dialog.setHeaderText(profile.protocol() + " · " + profile.endpoint());
        var secret = new PasswordField();
        secret.setPromptText(TEXTS.text("server.savedSecret"));
        var retention = new Label(profile.days() == 0 ? TEXTS.text("server.noDelete")
                : TEXTS.text("server.days", profile.days()));
        var fields = new javafx.scene.layout.VBox(8, retention, new Label(TEXTS.text("server.password")), secret);
        dialog.getDialogPane().setContent(fields);
        var run = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(run, ButtonType.CANCEL);
        dialog.setResultConverter(button -> button == run ? new Login(profile, secret.getText(), false) : null);
        var login = dialog.showAndWait();
        secret.clear();
        return login;
    }

    /**
     * Opens the profile editor and returns an accepted login configuration.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param source configured mail synchronization source and its profile
     * @return matching entry when present
     */
    static Optional<Login> settings(Window owner, ArchiveDatabase.Source source) {
        var dialog = new Dialog<Login>();
        dialog.initOwner(owner);
        dialog.setTitle(TEXTS.text("server.connection"));
        var draft = new ConnectionForm.Draft(source == null ? null : source.profile());
        try (var models = new ViewModelContext();
             var view = ViewLoader.loadWithDependencies(ConnectionDialog.class.getResource("ConnectionForm.fxml"),
                     draft, ArchiveViews.dependencies(CONTROLLERS), models)) {
            var fields = (ConnectionForm.Fields) view.getViewModel();
            dialog.getDialogPane().setContent(view.getRoot());
            var save = new ButtonType(TEXTS.text("server.save"), ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
            var result = new javafx.beans.property.SimpleObjectProperty<Login>();
            var button = dialog.getDialogPane().lookupButton(save);
            javafx.event.EventHandler<javafx.event.ActionEvent> validate = event -> {
                try {
                    result.set(fields.login());
                } catch (RuntimeException invalid) {
                    fields.errorProperty().set(TEXTS.text("validation.connection", invalid.getMessage()));
                    event.consume();
                }
            };
            button.addEventFilter(javafx.event.ActionEvent.ACTION, validate);
            dialog.setResultConverter(chosen -> chosen == save ? result.get() : null);
            try {
                return dialog.showAndWait();
            } finally {
                button.removeEventFilter(javafx.event.ActionEvent.ACTION, validate);
                fields.secretProperty().set("");
                dialog.getDialogPane().setContent(null);
            }
        }
    }
}
