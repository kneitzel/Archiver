package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Named;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;

/** Connects the mail-management controls to the active account model. */
@Named
@ViewModelClass(MailDialog.Controls.class)
public final class MailControls implements HasViewModel {

    /** Creates an instance of {@code MailControls}. */
    public MailControls() {}

    /** FXML list view for accounts in the mail controls view. */
    @FXML private ListView<Account> accounts;
    /** FXML button for configure in the mail controls view. */
    @FXML private Button configure;
    /** FXML button for close in the mail controls view. */
    @FXML private Button close;

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        ((MailDialog.Controls) viewModel).installAccounts(accounts);
        ArchiveIcons.CONNECTION.install(configure, "Serververbindung …");
        ArchiveIcons.CLOSE.install(close, "Schließen");
    }
}
