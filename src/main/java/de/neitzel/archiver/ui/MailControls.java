package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.Account;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Named;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;

@Named
@ViewModelClass(MailDialog.Controls.class)
public final class MailControls implements HasViewModel {
    @FXML private ListView<Account> accounts;
    @FXML private Button configure;
    @FXML private Button close;

    @Override
    public void setViewModel(ViewModel viewModel) {
        ((MailDialog.Controls) viewModel).installAccounts(accounts);
        ArchiveIcons.CONNECTION.install(configure, "Serververbindung …");
        ArchiveIcons.CLOSE.install(close, "Schließen");
    }
}
