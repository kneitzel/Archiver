package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Profile;
import de.neitzel.archiver.archive.ImapImport;
import de.neitzel.fx.i18n.Messages;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Named;
import java.net.URI;
import java.util.List;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.binding.StringBinding;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import lombok.Getter;
import lombok.experimental.Accessors;

/** Presents protocol-specific connection settings and maps them to a draft profile. */
@Named
@ViewModelClass(ConnectionForm.Fields.class)
public final class ConnectionForm implements HasViewModel {

    /** Creates an instance of {@code ConnectionForm}. */
    public ConnectionForm() {}

    /** FXML combo box for protocol in the connection form view. */
    @FXML private ComboBox<String> protocol;
    // Declares the element type of both FXML bindings on the security selector.
    /** FXML combo box for security in the connection form view. */
    @FXML private ComboBox<String> security;

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        protocol.getItems().setAll("IMAP", "JMAP");
    }

    /**
     * Editable connection form initialized from the supplied server profile.
     *
     * @param profile server settings and synchronization scope for the account
     */
    record Draft(Profile profile) {}

    /** Editable connection properties and validation logic shared by the protocol forms. */
    @Getter
    @Accessors(fluent = true)
    public static final class Fields extends ViewModel {
        /**
         * Resolves localized messages for the connection form.
         *
         * @return localized messages for the connection form
         */
        private Messages messages() {
            return MailLanguage.LANGUAGES.forClass(ConnectionDialog.class);
        }

        /** Observable protocol bound by the connection form view. */
        private final StringProperty protocolProperty = new SimpleStringProperty("IMAP");
        /** Observable endpoint bound by the connection form view. */
        private final StringProperty endpointProperty = new SimpleStringProperty("");
        /** Observable user bound by the connection form view. */
        private final StringProperty userProperty = new SimpleStringProperty("");
        /** Observable port bound by the connection form view. */
        private final StringProperty portProperty = new SimpleStringProperty("993");
        /** Observable security bound by the connection form view. */
        private final StringProperty securityProperty = new SimpleStringProperty("TLS");
        /** Observable account bound by the connection form view. */
        private final StringProperty accountProperty = new SimpleStringProperty("");
        /** Observable folders bound by the connection form view. */
        private final StringProperty foldersProperty = new SimpleStringProperty("");
        /** Observable days bound by the connection form view. */
        private final StringProperty daysProperty = new SimpleStringProperty("0");
        /** Observable secret bound by the connection form view. */
        private final StringProperty secretProperty = new SimpleStringProperty("");
        /** Observable error bound by the connection form view. */
        private final StringProperty errorProperty = new SimpleStringProperty("");
        /** Observable remember bound by the connection form view. */
        private final BooleanProperty rememberProperty = new SimpleBooleanProperty();
        /** Observable security choices bound by the connection form view. */
        private final ObjectProperty<ObservableList<String>> securityChoicesProperty =
                new SimpleObjectProperty<>(FXCollections.observableArrayList());
        /** Observable is IMAP bound by the connection form view. */
        private final BooleanBinding isImapProperty = protocolProperty.isEqualTo("IMAP");
        /** Observable is JMAP bound by the connection form view. */
        private final BooleanBinding isJmapProperty = isImapProperty.not();
        /** Observable use saved secret bound by the connection form view. */
        private final BooleanBinding useSavedSecretProperty = rememberProperty.not();
        /** Observable endpoint example bound by the connection form view. */
        private final StringBinding endpointExampleProperty = Bindings.when(isImapProperty)
                .then("imap.example.org").otherwise("https://mail.example.org/.well-known/jmap");

        /**
         * Initializes the fields for connection form with the supplied draft.
         *
         * @param draft editable parameters awaiting validation or acceptance
         */
        public Fields(Draft draft) {
            super(draft);
            var profile = draft.profile();
            if (profile != null) {
                protocolProperty.set(profile.protocol());
                endpointProperty.set(profile.endpoint());
                userProperty.set(profile.user());
                portProperty.set(Integer.toString(profile.port()));
                securityProperty.set(profile.security());
                accountProperty.set(profile.remoteAccount());
                foldersProperty.set(String.join("\n", profile.folders()));
                daysProperty.set(Integer.toString(profile.days()));
            }
            updateChoices();
            protocolProperty.addListener((property, before, next) -> {
                updateChoices();
                securityProperty.set(securityChoicesProperty.get().getFirst());
                endpointProperty.set("");
                accountProperty.set("");
                daysProperty.set("0");
                secretProperty.set("");
                portProperty.set("993");
                errorProperty.set("");
            });
            securityProperty.addListener((property, before, next) -> {
                if (isImapProperty.get()) {
                    portProperty.set("STARTTLS".equals(next) ? "143" : "993");
                }
            });
        }

        /** Refreshes protocol-specific options for the connection form. */
        private void updateChoices() {
            securityChoicesProperty.get().setAll(isImapProperty.get()
                    ? List.of("TLS", "STARTTLS") : List.of("Bearer", "Basic"));
        }

        /**
         * Validates the credential settings before producing the accepted login.
         *
         * @return accepted credentials and connection profile
         */
        ConnectionDialog.Login login() {
            if (rememberProperty.get() && secretProperty.get().isEmpty()) {
                throw new IllegalArgumentException(messages().text("validation.token"));
            }
            var days = daysProperty.get().isBlank() ? 0 : Integer.parseInt(daysProperty.get().strip());
            var folders = foldersProperty.get().lines().map(String::strip)
                    .filter(line -> !line.isEmpty()).distinct().toList();
            var profile = isImapProperty.get()
                    ? Profile.imap(new ImapImport.Settings(endpointProperty.get(),
                            Integer.parseInt(portProperty.get()), ImapImport.Security.valueOf(securityProperty.get()),
                            userProperty.get(), folders, days))
                    : jmap(folders, days);
            boolean remember = rememberProperty.get();
            return new ConnectionDialog.Login(profile, remember ? secretProperty.get() : "", remember);
        }

        /**
         * Parses and validates the JMAP endpoint from the editable connection fields.
         *
         * @param folders folder names or records in the current scope
         * @param days retention interval in days
         * @return connection profile with the requested protocol settings
         */
        private Profile jmap(List<String> folders, int days) {
            var uri = URI.create(endpointProperty.get().strip());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new IllegalArgumentException(messages().text("validation.url"));
            }
            return new Profile("JMAP", uri.toString(), userProperty.get().strip(), accountProperty.get().strip(),
                    0, securityProperty.get(), folders, days);
        }
    }
}
