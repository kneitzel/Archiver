package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import de.neitzel.fx.view.AsyncCommand;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.ViewModel;
import lombok.AccessLevel;
import lombok.Getter;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

/** Coordinates account configuration, synchronization and the permissions required for retention. */
public final class MailDialog extends MailAccountModel {
    /** Controllers used by mail dialog. */
    private static final ApplicationContext CONTROLLERS = new ApplicationContext(MailControls.class);

    /** Control used to display or edit window in mail dialog. */
    private final Stage window = new Stage();
    /** Mail account, message or metadata involved in the operation. */
    private final MailAccounts mail;
    /** Context that resolves and owns the view models for this component. */
    private final ViewModelContext models = new ViewModelContext();
    /** Mail operation that owns the current busy state. */
    private AsyncCommand<?> activeRun;
    /** Listener observing changes in the sample folder grid state. */
    private boolean changed;

    /**
     * Initializes the mail dialog with the supplied owner.
     *
     * @param owner JavaFX parent window for the dialog or failure alert
     * @param mail coordinator for the archive's configured mail accounts
     */
    MailDialog(Window owner, MailAccounts mail) {
        this.mail = mail;
        window.initOwner(owner);
        window.initModality(Modality.WINDOW_MODAL);
        window.setTitle("Archiver – Mailkonten");
        window.setOnCloseRequest(event -> {
            if (busy.get()) {
                event.consume();
            }
        });
        try {
            var view = ViewLoader.loadWithDependencies(MailDialog.class.getResource("MailControls.fxml"), this, ArchiveViews.dependencies(CONTROLLERS), models);
            window.setScene(new Scene(view.getRoot(), 735, 485));
        } catch (RuntimeException failure) {
            models.close();
            throw failure;
        }
        window.setOnHidden(event -> {
            if (activeRun != null) activeRun.close();
            detachAccounts();
            models.close();
        });
    }

    /** Reloads available mail accounts and displays their management window. */
    void show() {
        reload(null, "");
        window.showAndWait();
    }

    /**
     * Returns changed for mail dialog.
     *
     * @return changed for mail dialog
     */
    boolean changed() {
        return changed;
    }

    /**
     * Account name and selected local folder accepted by the creation dialog.
     *
     * @param name name used to register, select or present the item
     * @param folder folder within the current archive or mailbox scope
     */
    private record NewAccount(String name, String folder) {}

    /** Collects the local account name and folder before creating a mail account. */
    private void create() {
        var name = new TextField();
        name.setId("mail-account-name");
        var folder = new TextField();
        folder.setId("mail-account-folder");
        folder.setPromptText("Meine Emails/Privat");
        var nameLabel = new Label("Kontoname");
        nameLabel.setLabelFor(name);
        var folderLabel = new Label("Ordnerpfad relativ zum Archiv");
        folderLabel.setLabelFor(folder);
        var prompt = new Dialog<NewAccount>();
        prompt.initOwner(window);
        prompt.setTitle("Neues Mailkonto");
        prompt.getDialogPane().setContent(new VBox(8, nameLabel, name, folderLabel, folder));
        var create = new ButtonType("Anlegen", ButtonBar.ButtonData.OK_DONE);
        prompt.getDialogPane().getButtonTypes().setAll(create, ButtonType.CANCEL);
        prompt.getDialogPane().lookupButton(create).disableProperty().bind(
                Bindings.createBooleanBinding(() -> name.getText().isBlank() || folder.getText().isBlank(),
                        name.textProperty(), folder.textProperty()));
        prompt.setResultConverter(button -> button == create ? new NewAccount(name.getText(), folder.getText()) : null);
        prompt.showAndWait().ifPresent(draft ->
                run("Mailkonto wird angelegt …", () -> mail.create(draft.name(), draft.folder()), created -> {
                    changed = true;
                    reload(created, "Mailkonto angelegt. Du kannst jetzt eine Serververbindung einrichten.");
                }));
    }

    /** Opens the connection settings for the selected account. */
    private void configure() {
        var account = selected();
        ConnectionDialog.settings(window, source.get()).ifPresent(login ->
                accountAction("Serververbindung wird gespeichert …", () -> {
                    var saved = mail.configure(account, login.profile());
                    if (login.remember()) {
                        login.credential(saved);
                    }
                    return "Serververbindung gespeichert.";
                }));
    }

    /** Starts the appropriate confirmation step for retention release. */
    private void release() {
        if (phase.get() == Phase.VERIFIED) {
            confirmRelease(selected(), source.get(), "");
        } else {
            sync(Run.VERIFY, true);
        }
    }

    /**
     * Obtains confirmation before granting the selected server permission.
     *
     * @param account registered local mail account and its archive root
     * @param connection open connection used by the operation
     * @param summary summary to display for the current result
     */
    private void confirmRelease(Account account, Source connection, String summary) {
        var message = new Alert(Alert.AlertType.CONFIRMATION,
                "Serverlöschungen für „" + account.name() + "“ an diesem Speicherort freigeben?\n"
                + "Aufbewahrungsfrist: " + connection.profile().days() + " Tage. Die Freigabe allein löscht keine Nachrichten.",
                ButtonType.OK, ButtonType.CANCEL);
        message.initOwner(window);
        message.setHeaderText("Separate Freigabe für Serverlöschungen");
        if (message.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            accountAction("Serverlöschungen werden freigegeben …", () -> {
                mail.release(account);
                return "Serverlöschungen für diese Archivsitzung freigegeben.";
            });
        } else {
            updateDetails(summary);
        }
    }

    /** Captures one invocation of the synchronization fixture. */
    private enum Run {
        /** Fetch option in the run selection. */
        FETCH,
        /** Verify option in the run selection. */
        VERIFY,
        /** Delete option in the run selection. */
        DELETE }

    /**
     * Starts the selected mail synchronization phase.
     *
     * @param mode mail operation selected in the management dialog
     */
    private void sync(Run mode) {
        sync(mode, false);
    }

    /**
     * Starts the selected mail synchronization phase.
     *
     * @param mode mail operation selected in the management dialog
     * @param offerRelease whether to offer the retention permission step after verification
     */
    private void sync(Run mode, boolean offerRelease) {
        var account = selected();
        var connection = source.get();
        boolean enable = offerRelease && phase.get() == Phase.DISABLED;
        String action = switch (mode) {
            case FETCH -> "Abrufen ohne Löschen";
            case VERIFY -> offerRelease ? "Prüflauf für Löschfreigabe" : "Prüflauf ohne Löschen";
            case DELETE -> "Löschlauf jetzt starten";
        };
        String title = offerRelease ? "Serverlöschungen freigeben · Prüflauf ohne Löschen" : action;
        ConnectionDialog.synchronize(window, connection, title, action).ifPresent(login -> {
            changed = true;
            run(action + " …", progress -> {
                var secret = login.credential(connection);
                if (enable) {
                    mail.enable(account);
                }
                return switch (mode) {
                    case FETCH -> mail.fetch(account, secret, progress);
                    case VERIFY -> mail.verify(account, secret, progress);
                    case DELETE -> mail.delete(account, secret, progress);
                };
            }, result -> {
                String summary = result.downloaded() + " geladen · " + result.confirmed()
                        + " im Prüflauf bestätigt · " + result.unconfirmed()
                        + " Serverobjekte mit unbestätigten Bindungen · " + result.deleted() + " auf dem Server gelöscht";
                if (mode == Run.VERIFY && !result.checks().isEmpty()) {
                    var report = new Alert(Alert.AlertType.INFORMATION, summary);
                    report.initOwner(window);
                    report.setHeaderText("Ergebnis des Prüflaufs ohne Löschen");
                    var rows = new ListView<MailAccounts.CheckedMessage>();
                    rows.getItems().setAll(result.checks());
                    rows.setPrefSize(740, 310);
                    report.getDialogPane().setExpandableContent(rows);
                    report.getDialogPane().setExpanded(true);
                    report.showAndWait();
                }
                if (offerRelease) {
                    confirmRelease(account, connection, summary);
                } else {
                    updateDetails(summary);
                }
            });
        });
    }

    /**
     * Reloads the accounts in the background and restores the requested selection.
     *
     * @param selection items targeted by the command
     * @param message message being processed or text displayed to the user
     */
    private void reload(Account selection, String message) {
        run("Mailkonten werden geladen …", mail::accounts, items -> {
            busy.set(true);
            accounts.getItems().setAll(items);
            if (selection == null) {
                accounts.getSelectionModel().selectFirst();
            } else {
                accounts.getSelectionModel().select(selection);
            }
            busy.set(false);
            updateDetails(message);
        });
    }

    /**
     * Returns get for mail dialog.
     *
     * @return get for mail dialog
     */
    private Account selected() {
        return account.get();
    }

    /** {@inheritDoc} */
    @Override
    void selection() {
        if (!busy.get()) {
            updateDetails("");
        }
    }

    /**
     * Builds a command targeting the currently selected mail account.
     *
     * @param message message being processed or text displayed to the user
     * @param task background work to execute
     */
    private void accountAction(String message, Callable<String> task) {
        run(message, task, this::updateDetails);
    }

    /**
     * Refreshes the details and actions that apply to the current account.
     *
     * @param message message being processed or text displayed to the user
     */
    private void updateDetails(String message) {
        var account = selected();
        if (account == null) {
            describe(null, null, Phase.DISABLED, message);
            return;
        }
        record State(Source source, Phase phase) {}
        run("Kontostatus wird gelesen …", () -> new State(mail.active(account), mail.phase(account)),
                state -> describe(account, state.source(), state.phase(), message));
    }

    /**
     * Mail task executed by the dialog background worker.
     *
     * @param <T> type of the value produced by the operation
     */
    @FunctionalInterface
    private interface MailWork<T> {
        /**
         * Executes the mail operation while reporting progress to the dialog.
         *
         * @param progress callback receiving synchronization or scan progress
         * @return value produced by the supplied operation
         * @throws Exception if the underlying operation cannot be completed
         */
        T call(Consumer<String> progress) throws Exception;
    }

    /**
     * Executes a mail operation in the background and delivers its result to the view.
     *
     * @param <T> type of the value produced by the operation
     * @param message message being processed or text displayed to the user
     * @param work operation carried out by the worker
     * @param done callback invoked after successful completion
     */
    private <T> void run(String message, Callable<T> work, Consumer<T> done) {
        run(message, progress -> work.call(), done);
    }

    /**
     * Executes a mail operation in the background and delivers its result to the view.
     *
     * @param <T> type of the value produced by the operation
     * @param message message being processed or text displayed to the user
     * @param work operation carried out by the worker
     * @param done callback invoked after successful completion
     */
    private <T> void run(String message, MailWork<T> work, Consumer<T> done) {
        if (busy.get()) return;
        var worker = Thread.ofVirtual().name("archiver-mail").factory();
        var run = new AsyncCommand<T>(busy.not(), job -> worker.newThread(job).start(), () -> new Task<>() {
            @Override protected T call() throws Exception {
                return work.call(this::updateMessage);
            }
        });
        activeRun = run;
        run.stateProperty().addListener((observable, before, after) -> {
            switch (after.phase()) {
                case RUNNING -> {
                    busy.set(true);
                    status.set(after.message().isEmpty() ? message : after.message());
                }
                case SUCCEEDED -> {
                    finish(run);
                    done.accept(after.result());
                }
                case FAILED -> {
                    source.set(null);
                    phase.set(Phase.DISABLED);
                    finish(run);
                    var failure = after.error();
                    var alert = new Alert(Alert.AlertType.ERROR, failure.getMessage());
                    alert.initOwner(window);
                    alert.showAndWait();
                    if (selected() != null && !message.equals("Kontostatus wird gelesen …")) {
                        updateDetails("Aktion fehlgeschlagen.");
                    } else {
                        status.set("Aktion fehlgeschlagen.");
                    }
                }
                default -> { }
            }
        });
        run.getCommand().execute();
    }

    /**
     * Clears the running operation and releases its resources.
     *
     * @param run active synchronization or background job
     */
    private void finish(AsyncCommand<?> run) {
        activeRun = null;
        busy.set(false);
        run.close();
    }

    /** Activates the chosen account for subsequent mail operations. */
    private void activateAccount() {
        var selected = selected();
        accountAction("Mailabgleich wird aktiviert …", () -> {
            mail.enable(selected);
            return "Mailabgleich aktiviert. Serverlöschungen sind gesperrt.";
        });
    }

    /** Revokes the selected account's server-operation grant. */
    private void revokeRelease() {
        var selected = selected();
        accountAction("Freigabe wird widerrufen …", () -> {
            mail.revoke(selected);
            return "Serverlöschungen sind gesperrt.";
        });
    }

    /** {@inheritDoc} */
    @Override
    void perform(Action action) {
        switch (action) {
            case CREATE -> create();
            case CONFIGURE -> configure();
            case ACTIVATE -> activateAccount();
            case FETCH -> sync(Run.FETCH);
            case VERIFY -> sync(Run.VERIFY);
            case RELEASE -> release();
            case REVOKE -> revokeRelease();
            case EXPIRE -> sync(Run.DELETE);
            case CLOSE -> window.close();
        }
    }

    /** Application rules and actions for one mail account window. */
    @Getter
    public static final class Controls extends ViewModel {
        /** Dialog associated with the current view. */
        @Getter(AccessLevel.NONE) private final MailAccountModel dialog;
        /** Command for the create action in mail dialog. */
        private final Command create;
        /** Command for the configure action in mail dialog. */
        private final Command configure;
        /** Command for the activate action in mail dialog. */
        private final Command activate;
        /** Command for the fetch action in mail dialog. */
        private final Command fetch;
        /** Command for the verify action in mail dialog. */
        private final Command verify;
        /** Command for the release action in mail dialog. */
        private final Command release;
        /** Command for the revoke action in mail dialog. */
        private final Command revoke;
        /** Command for the expire action in mail dialog. */
        private final Command expire;
        /** Command for the close action in mail dialog. */
        private final Command close;

        /**
         * Initializes the controls for mail dialog with the supplied dialog.
         *
         * @param dialog dialog whose controls are being bound or inspected
         */
        public Controls(MailDialog dialog) { this((MailAccountModel) dialog); }

        /**
         * Initializes the controls for mail dialog with the supplied dialog.
         *
         * @param dialog dialog whose controls are being bound or inspected
         */
        public Controls(MailAccountModel dialog) {
            super(dialog);
            this.dialog = dialog;
            var idle = dialog.busy.not();
            var selected = dialog.account.isNotNull();
            var connected = dialog.source.isNotNull();
            var disabled = dialog.phase.isEqualTo(Phase.DISABLED);
            var released = dialog.phase.isEqualTo(Phase.RELEASED);
            var retention = Bindings.createBooleanBinding(() -> dialog.source.get() != null
                    && dialog.source.get().profile().days() > 0, dialog.source);
            var canRun = idle.and(selected).and(connected).and(disabled.not());
            var canRunDelete = canRun.and(released).and(retention);
            create = new Command(idle, () -> dialog.perform(Action.CREATE));
            configure = new Command(idle.and(selected), () -> dialog.perform(Action.CONFIGURE));
            activate = new Command(idle.and(selected).and(connected).and(disabled), () -> dialog.perform(Action.ACTIVATE));
            fetch = new Command(canRun, () -> dialog.perform(Action.FETCH));
            verify = new Command(canRun, () -> dialog.perform(Action.VERIFY));
            release = new Command(idle.and(selected).and(retention).and(released.not()), () -> dialog.perform(Action.RELEASE));
            revoke = new Command(idle.and(selected).and(released), () -> dialog.perform(Action.REVOKE));
            expire = new Command(canRunDelete, () -> dialog.perform(Action.EXPIRE));
            close = new Command(idle, () -> dialog.perform(Action.CLOSE));
        }

        /**
         * Exposes observable busy for bindings in mail dialog.
         *
         * @return the observable busy used by the view
         */
        public javafx.beans.property.ReadOnlyBooleanProperty busyProperty() { return dialog.busy; }
        /**
         * Exposes observable status for bindings in mail dialog.
         *
         * @return the observable status used by the view
         */
        public javafx.beans.property.ReadOnlyStringProperty statusProperty() { return dialog.status; }
        /**
         * Exposes observable details for bindings in mail dialog.
         *
         * @return the observable details used by the view
         */
        public javafx.beans.property.ReadOnlyStringProperty detailsProperty() { return dialog.details; }

        /**
         * Replaces the accounts and restores a matching selection when possible.
         *
         * @param accounts control displaying the configured mail accounts
         */
        void installAccounts(ListView<Account> accounts) {
            dialog.installAccounts(accounts);
        }
    }
}
