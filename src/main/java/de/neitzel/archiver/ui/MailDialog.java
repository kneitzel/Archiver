package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import de.neitzel.fx.view.AsyncCommand;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.value.ChangeListener;
import javafx.concurrent.Task;
import lombok.AccessLevel;
import lombok.Getter;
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

public final class MailDialog {
    private static final ApplicationContext CONTROLLERS = new ApplicationContext(MailControls.class);

    private final Stage window = new Stage();
    private final MailAccounts mail;
    private final ViewModelContext models = new ViewModelContext();
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final SimpleObjectProperty<Account> account = new SimpleObjectProperty<>();
    private final SimpleObjectProperty<Source> source = new SimpleObjectProperty<>();
    private final SimpleObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.DISABLED);
    private final SimpleStringProperty details = new SimpleStringProperty("");
    private final SimpleStringProperty status = new SimpleStringProperty("");
    private final ChangeListener<Account> selectionChanged = (value, old, next) -> selection();
    private ListView<Account> accounts;
    private AsyncCommand<?> activeRun;
    private boolean changed;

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
            var view = ViewLoader.load(MailDialog.class.getResource("MailControls.fxml"), this, CONTROLLERS, models);
            window.setScene(new Scene(view.getRoot(), 735, 485));
        } catch (RuntimeException failure) {
            models.close();
            throw failure;
        }
        window.setOnHidden(event -> {
            if (activeRun != null) activeRun.close();
            account.removeListener(selectionChanged);
            account.unbind();
            models.close();
        });
    }

    void installAccounts(ListView<Account> list) {
        accounts = list;
        account.bind(list.getSelectionModel().selectedItemProperty());
        account.addListener(selectionChanged);
    }

    void show() {
        reload(null, "");
        window.showAndWait();
    }

    boolean changed() {
        return changed;
    }

    private record NewAccount(String name, String folder) {}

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

    private void release() {
        if (phase.get() == Phase.VERIFIED) {
            confirmRelease(selected(), source.get(), "");
        } else {
            sync(Run.VERIFY, true);
        }
    }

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

    private enum Run { FETCH, VERIFY, DELETE }

    private void sync(Run mode) {
        sync(mode, false);
    }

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

    private Account selected() {
        return account.get();
    }

    private void selection() {
        if (!busy.get()) {
            updateDetails("");
        }
    }

    private void accountAction(String message, Callable<String> task) {
        run(message, task, this::updateDetails);
    }

    private void updateDetails(String message) {
        var account = selected();
        if (account == null) {
            source.set(null);
            phase.set(Phase.DISABLED);
            details.set("");
            status.set(message);
            return;
        }
        record State(Source source, Phase phase) {}
        run("Kontostatus wird gelesen …", () -> new State(mail.active(account), mail.phase(account)), state -> {
            source.set(state.source());
            phase.set(state.phase());
            var connectionSource = state.source();
            String connection = connectionSource == null ? "Lokaler EML-Bestand · kein Serverprofil"
                    : connectionSource.profile().protocol() + " · " + connectionSource.profile().endpoint()
                    + " · Frist " + connectionSource.profile().days() + " Tage";
            String activation = switch (state.phase()) {
                case DISABLED -> "Abgleich deaktiviert";
                case ENABLED -> "Abgleich aktiv · Serverlöschungen gesperrt";
                case VERIFIED -> "Prüflauf erfolgreich · Serverlöschungen gesperrt";
                case RELEASED -> "Serverlöschungen freigegeben";
            };
            String retention = connectionSource != null && connectionSource.profile().days() == 0
                    ? "\nFür die Löschfreigabe ist eine Aufbewahrungsfrist erforderlich." : "";
            details.set(account.root() + "\n" + connection + "\n" + activation + retention);
            status.set(message);
        });
    }

    @FunctionalInterface
    private interface MailWork<T> {
        T call(Consumer<String> progress) throws Exception;
    }

    private <T> void run(String message, Callable<T> work, Consumer<T> done) {
        run(message, progress -> work.call(), done);
    }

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

    private void finish(AsyncCommand<?> run) {
        activeRun = null;
        busy.set(false);
        run.close();
    }

    private void activateAccount() {
        var selected = selected();
        accountAction("Mailabgleich wird aktiviert …", () -> {
            mail.enable(selected);
            return "Mailabgleich aktiviert. Serverlöschungen sind gesperrt.";
        });
    }

    private void revokeRelease() {
        var selected = selected();
        accountAction("Freigabe wird widerrufen …", () -> {
            mail.revoke(selected);
            return "Serverlöschungen sind gesperrt.";
        });
    }

    /** Application rules and actions for one mail account window. */
    @Getter
    public static final class Controls extends ViewModel {
        @Getter(AccessLevel.NONE) private final MailDialog dialog;
        private final Command create;
        private final Command configure;
        private final Command activate;
        private final Command fetch;
        private final Command verify;
        private final Command release;
        private final Command revoke;
        private final Command expire;
        private final Command close;

        public Controls(MailDialog dialog) {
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
            create = new Command(idle, dialog::create);
            configure = new Command(idle.and(selected), dialog::configure);
            activate = new Command(idle.and(selected).and(connected).and(disabled), dialog::activateAccount);
            fetch = new Command(canRun, () -> dialog.sync(Run.FETCH));
            verify = new Command(canRun, () -> dialog.sync(Run.VERIFY));
            release = new Command(idle.and(selected).and(retention).and(released.not()), dialog::release);
            revoke = new Command(idle.and(selected).and(released), dialog::revokeRelease);
            expire = new Command(canRunDelete, () -> dialog.sync(Run.DELETE));
            close = new Command(idle, dialog.window::close);
        }

        public javafx.beans.property.ReadOnlyBooleanProperty busyProperty() { return dialog.busy; }
        public javafx.beans.property.ReadOnlyStringProperty statusProperty() { return dialog.status; }
        public javafx.beans.property.ReadOnlyStringProperty detailsProperty() { return dialog.details; }

        void installAccounts(ListView<Account> accounts) {
            dialog.installAccounts(accounts);
        }
    }
}
