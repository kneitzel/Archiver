package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.archiver.archive.ArchiveDatabase.Source;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import javafx.beans.property.*;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.ListView;

/** State and command availability for one account management form. */
public abstract class MailAccountModel {

    /** Creates an instance of {@code MailAccountModel}. */
    public MailAccountModel() {}

    /** Mail-account operation dispatched by the management controls. */
    enum Action {
        /** Create option in the action selection. */
        CREATE,
        /** Configure option in the action selection. */
        CONFIGURE,
        /** Activate option in the action selection. */
        ACTIVATE,
        /** Fetch option in the action selection. */
        FETCH,
        /** Verify option in the action selection. */
        VERIFY,
        /** Release option in the action selection. */
        RELEASE,
        /** Revoke option in the action selection. */
        REVOKE,
        /** Expire option in the action selection. */
        EXPIRE,
        /** Close option in the action selection. */
        CLOSE }
    /**
     * Dispatches the requested management action for the selected mail account.
     *
     * @param action operation to perform for the current selection
     */
    abstract void perform(Action action);
    /** Responds to a change in account selection. */
    abstract void selection();

    /** Observable busy used by mail account model. */
    final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    /** Observable account used by mail account model. */
    final SimpleObjectProperty<Account> account = new SimpleObjectProperty<>();
    /** Observable source used by mail account model. */
    final SimpleObjectProperty<Source> source = new SimpleObjectProperty<>();
    /** Observable phase used by mail account model. */
    final SimpleObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.DISABLED);
    /** Observable details used by mail account model. */
    final SimpleStringProperty details = new SimpleStringProperty("");
    /** Current operation or selection message shown in the view. */
    final SimpleStringProperty status = new SimpleStringProperty("");
    /** Listener that refreshes actions when the account selection changes. */
    private final ChangeListener<Account> selectionChanged = (value, old, next) -> selection();
    /** Control used to display or edit accounts in mail account model. */
    ListView<Account> accounts;

    /**
     * Replaces the accounts and restores a matching selection when possible.
     *
     * @param list collection to populate or inspect
     */
    void installAccounts(ListView<Account> list) {
        accounts = list;
        account.bind(list.getSelectionModel().selectedItemProperty());
        account.addListener(selectionChanged);
    }

    /** Detaches the model from the previously installed accounts. */
    void detachAccounts() {
        account.removeListener(selectionChanged);
        account.unbind();
    }

    /**
     * Updates the model with the active source and its current permission phase.
     *
     * @param selected value or rows currently selected
     * @param connectionSource configured remote source for this account
     * @param currentPhase synchronization permission level of the active account
     * @param message message being processed or text displayed to the user
     */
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
