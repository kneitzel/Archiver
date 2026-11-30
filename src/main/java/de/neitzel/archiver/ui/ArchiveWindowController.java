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

/** Connects the window's FXML controls to archive commands and recent locations. */
@Named
@ViewModelClass(ArchiveBrowser.WindowViewModel.class)
public final class ArchiveWindowController implements HasViewModel, AutoCloseable {

    /** Creates an instance of {@code ArchiveWindowController}. */
    public ArchiveWindowController() {}

    /** Window that owns the controls or operation. */
    private ArchiveWindowModel window;

    /** FXML tree view for folders in the archive window controller view. */
    @FXML private TreeView<Folder> folders;
    /** FXML dock pane for dock pane in the archive window controller view. */
    @FXML private DockPane dockPane;
    /** FXML menu for recent in the archive window controller view. */
    @FXML private Menu recent;
    /** FXML button for trash in the archive window controller view. */
    @FXML private Button trash;

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        window = ((ArchiveBrowser.WindowViewModel) viewModel).getWindow();
        window.configureWindow(folders, trash, dockPane);
    }

    /** Rebuilds the recent archive or catalog menu from saved locations. */
    @FXML
    private void populateRecent() {
        window.populateRecent(recent);
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        if (window != null) {
            window.releaseWindowControls();
        }
    }
}
