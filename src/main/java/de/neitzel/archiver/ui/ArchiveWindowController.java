package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.fx.docking.DockPane;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Named;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Menu;
import javafx.scene.control.TreeView;

@Named
@ViewModelClass(ArchiveBrowser.WindowViewModel.class)
public final class ArchiveWindowController implements HasViewModel, AutoCloseable {
    private ArchiveBrowser browser;

    @FXML private TreeView<Folder> folders;
    @FXML private DockPane dockPane;
    @FXML private Menu recent;
    @FXML private Button trash;

    @Override
    public void setViewModel(ViewModel viewModel) {
        browser = ((ArchiveBrowser.WindowViewModel) viewModel).getBrowser();
        browser.configureWindow(folders, trash, dockPane);
    }

    @FXML
    private void populateRecent() {
        browser.populateRecent(recent);
    }

    @Override
    public void close() {
        if (browser != null) {
            browser.releaseWindowControls();
        }
    }
}
