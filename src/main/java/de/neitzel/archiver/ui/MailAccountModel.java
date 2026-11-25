package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import javafx.beans.property.*;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.ListView;

/** State and command availability for one account management form. */
public abstract class MailAccountModel {
    enum Action { CREATE, CONFIGURE, ACTIVATE, FETCH, VERIFY, RELEASE, REVOKE, EXPIRE, CLOSE }
    abstract void perform(Action action);
    abstract void selection();

    final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    final SimpleObjectProperty<Account> account = new SimpleObjectProperty<>();
    final SimpleObjectProperty<Source> source = new SimpleObjectProperty<>();
    final SimpleObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.DISABLED);
    final SimpleStringProperty details = new SimpleStringProperty("");
    final SimpleStringProperty status = new SimpleStringProperty("");
    private final ChangeListener<Account> selectionChanged = (value, old, next) -> selection();
    ListView<Account> accounts;

    void installAccounts(ListView<Account> list) {
        accounts = list;
        account.bind(list.getSelectionModel().selectedItemProperty());
        account.addListener(selectionChanged);
    }

    void detachAccounts() {
        account.removeListener(selectionChanged);
        account.unbind();
    }

    void describe(Account selected, Source connectionSource, Phase currentPhase, String message) {
        source.set(connectionSource);
        phase.set(currentPhase);
        status.set(message);
        if (selected == null) {
            details.set("");
            return;
        }
        String connection = connectionSource == null ? "Lokaler EML-Bestand · kein Serverprofil"
                : connectionSource.profile().protocol() + " · " + connectionSource.profile().endpoint()
                + " · Frist " + connectionSource.profile().days() + " Tage";
        String activation = switch (currentPhase) {
            case DISABLED -> "Abgleich deaktiviert";
            case ENABLED -> "Abgleich aktiv · Serverlöschungen gesperrt";
            case VERIFIED -> "Prüflauf erfolgreich · Serverlöschungen gesperrt";
            case RELEASED -> "Serverlöschungen freigegeben";
        };
        String retention = connectionSource != null && connectionSource.profile().days() == 0
                ? "\nFür die Löschfreigabe ist eine Aufbewahrungsfrist erforderlich." : "";
        details.set(selected.root() + "\n" + connection + "\n" + activation + retention);
    }
}
