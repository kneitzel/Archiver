package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

final class MailDialog {
    private final Stage window = new Stage();
    private final MailAccounts mail;
    private final ListView<Account> accounts = new ListView<>();
    private final Label details = new Label();
    private final Label status = new Label();
    private final Button configure = ArchiveIcons.CONNECTION.button("Serververbindung …");
    private final Button activate = new Button("Mailabgleich aktivieren");
    private final Button fetch = new Button("Abrufen ohne Löschen …");
    private final Button verify = new Button("Prüflauf ohne Löschen …");
    private final Button release = new Button("Serverlöschungen freigeben …");
    private final Button revoke = new Button("Freigabe widerrufen");
    private final Button expire = new Button("Löschlauf starten …");
    private final Button close = ArchiveIcons.CLOSE.button("Schließen");
    private boolean busy;
    private boolean changed;
    private Source source;
    private Phase phase = Phase.DISABLED;

    MailDialog(Window owner, MailAccounts mail) {
        this.mail = mail;
        window.initOwner(owner);
        window.initModality(Modality.WINDOW_MODAL);
        window.setTitle("Archiver – Mailkonten");
        window.setOnCloseRequest(event -> {
            if (busy) {
                event.consume();
            }
        });
        details.setWrapText(true);
        status.setWrapText(true);
        accounts.setPlaceholder(new Label("Keine Mailkonten übernommen."));
        accounts.getSelectionModel().selectedItemProperty().addListener((value, old, next) -> selection());

        configure.setOnAction(event -> configure());
        activate.setOnAction(event -> {
            var account = selected();
            accountAction("Mailabgleich wird aktiviert …", () -> {
                mail.enable(account);
                return "Mailabgleich aktiviert. Serverlöschungen sind gesperrt.";
            });
        });
        release.setOnAction(event -> release());
        revoke.setOnAction(event -> {
            var account = selected();
            accountAction("Freigabe wird widerrufen …", () -> {
                mail.revoke(account);
                return "Serverlöschungen sind gesperrt.";
            });
        });
        fetch.setOnAction(event -> sync(Run.FETCH));
        verify.setOnAction(event -> sync(Run.VERIFY));
        expire.setOnAction(event -> sync(Run.DELETE));
        close.setOnAction(event -> window.close());

        var layout = new VBox(12, accounts, details,
                new HBox(8, configure, activate), new HBox(8, fetch, verify),
                new HBox(8, release, revoke, expire), status, close);
        layout.setPadding(new Insets(16));
        VBox.setVgrow(accounts, Priority.ALWAYS);
        window.setScene(new Scene(layout, 735, 485));
    }

    void show() {
        reload(null, "");
        window.showAndWait();
    }

    boolean changed() {
        return changed;
    }

    private void configure() {
        var account = selected();
        ConnectionDialog.settings(window, source).ifPresent(login ->
                accountAction("Serververbindung wird gespeichert …", () -> {
                    var saved = mail.configure(account, login.profile());
                    if (login.remember()) {
                        login.credential(saved);
                    }
                    return "Serververbindung gespeichert.";
                }));
    }

    private void release() {
        if (phase == Phase.VERIFIED) {
            confirmRelease(selected(), source, "");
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
        var connection = source;
        boolean enable = offerRelease && phase == Phase.DISABLED;
        String action = switch (mode) {
            case FETCH -> "Abrufen ohne Löschen";
            case VERIFY -> offerRelease ? "Prüflauf für Löschfreigabe" : "Prüflauf ohne Löschen";
            case DELETE -> "Löschlauf jetzt starten";
        };
        String title = offerRelease ? "Serverlöschungen freigeben · Prüflauf ohne Löschen" : action;
        ConnectionDialog.synchronize(window, connection, title, action).ifPresent(login -> {
            changed = true;
            run(action + " …", () -> {
                var secret = login.credential(connection);
                if (enable) {
                    mail.enable(account);
                }
                Consumer<String> progress = text -> Platform.runLater(() -> status.setText(text));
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
            busy = true;
            accounts.getItems().setAll(items);
            if (selection == null) {
                accounts.getSelectionModel().selectFirst();
            } else {
                accounts.getSelectionModel().select(selection);
            }
            busy = false;
            updateDetails(message);
        });
    }

    private Account selected() {
        return accounts.getSelectionModel().getSelectedItem();
    }

    private void selection() {
        if (!busy) {
            updateDetails("");
        }
    }

    private void accountAction(String message, Callable<String> task) {
        run(message, task, this::updateDetails);
    }

    private void updateDetails(String message) {
        var account = selected();
        if (account == null) {
            source = null;
            phase = Phase.DISABLED;
            details.setText("");
            status.setText(message);
            buttons();
            return;
        }
        record State(Source source, Phase phase) {}
        run("Kontostatus wird gelesen …", () -> new State(mail.active(account), mail.phase(account)), state -> {
            source = state.source();
            phase = state.phase();
            String connection = source == null ? "Lokaler EML-Bestand · kein Serverprofil"
                    : source.profile().protocol() + " · " + source.profile().endpoint()
                    + " · Frist " + source.profile().days() + " Tage";
            String activation = switch (phase) {
                case DISABLED -> "Abgleich deaktiviert";
                case ENABLED -> "Abgleich aktiv · Serverlöschungen gesperrt";
                case VERIFIED -> "Prüflauf erfolgreich · Serverlöschungen gesperrt";
                case RELEASED -> "Serverlöschungen freigegeben";
            };
            String retention = source != null && source.profile().days() == 0
                    ? "\nFür die Löschfreigabe ist eine Aufbewahrungsfrist erforderlich." : "";
            details.setText(account.root() + "\n" + connection + "\n" + activation + retention);
            status.setText(message);
            buttons();
        });
    }

    private void buttons() {
        accounts.setDisable(busy);
        close.setDisable(busy);
        configure.setDisable(busy || selected() == null);
        activate.setDisable(busy || source == null || phase != Phase.DISABLED);
        fetch.setDisable(busy || phase == Phase.DISABLED);
        verify.setDisable(busy || phase == Phase.DISABLED);
        release.setDisable(busy || source == null || source.profile().days() == 0 || phase == Phase.RELEASED);
        revoke.setDisable(busy || phase != Phase.RELEASED);
        expire.setDisable(busy || phase != Phase.RELEASED);
    }

    private <T> void run(String message, Callable<T> work, Consumer<T> done) {
        busy = true;
        status.setText(message);
        buttons();
        var task = new Task<T>() {
            @Override protected T call() throws Exception {
                return work.call();
            }
        };
        task.setOnSucceeded(event -> {
            busy = false;
            buttons();
            done.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            busy = false;
            source = null;
            phase = Phase.DISABLED;
            buttons();
            var alert = new Alert(Alert.AlertType.ERROR, task.getException().getMessage());
            alert.initOwner(window);
            alert.showAndWait();
            // Refresh the gate after a failed run or attempted modification.
            if (selected() != null && !message.equals("Kontostatus wird gelesen …")) {
                updateDetails("Aktion fehlgeschlagen.");
            } else {
                status.setText("Aktion fehlgeschlagen.");
            }
        });
        Thread.ofVirtual().name("archiver-mail").start(task);
    }
}
