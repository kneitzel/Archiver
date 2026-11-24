package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.fx.docking.DockPane;
import de.neitzel.fx.view.Command;
import java.util.Map;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.control.Button;
import javafx.scene.control.Menu;
import javafx.scene.control.TreeView;

/** State, actions and control lifetime of one archive window. */
public interface ArchiveWindowModel {
    StringProperty statusProperty();
    SimpleBooleanProperty busyProperty();
    Map<String, Command> windowCommands();
    void configureWindow(TreeView<Folder> folders, Button trash, DockPane pane);
    void populateRecent(Menu recent);
    void releaseWindowControls();
}
