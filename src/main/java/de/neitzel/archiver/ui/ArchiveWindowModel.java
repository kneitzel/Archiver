package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Folder;
import de.neitzel.fx.docking.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import de.neitzel.fx.view.Command;
import java.util.Map;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.StringProperty;
import javafx.scene.control.Button;
import javafx.scene.control.Menu;
import javafx.scene.control.TreeView;

/** State, actions and control lifetime of one archive window. */
public interface ArchiveWindowModel {
    /**
     * Routes documents to their named group, or to the first central group after a rename.
     *
     * @param documents documents area or documents included in the operation
     * @param details view presenting document metadata and tags
     */
    record Destinations(String documents, String details) {
        /**
         * Extracts docking destinations from the center and peripheral layout groups.
         *
         * @param layout grid presentation to capture or restore
         * @return groups available for documents and details
         */
        public static Destinations from(DockLayout layout) {
            var center = new ArrayList<String>();
            collect(layout.getCenter(), center);
            var sides = new ArrayList<String>();
            for (var node : Arrays.asList(layout.getRight(), layout.getBottom(), layout.getLeft(), layout.getTop()))
                collect(node, sides);
            var groups = new ArrayList<>(center);
            groups.addAll(sides);
            if (groups.isEmpty()) throw new IllegalArgumentException("DockLayout requires a destination group");
            String documents = groups.contains("messages") ? "messages" : groups.getFirst();
            String details = groups.contains("details") ? "details"
                    : java.util.stream.Stream.concat(sides.stream(), center.stream())
                            .filter(id -> !id.equals(documents)).findFirst().orElse(documents);
            return new Destinations(documents, details);
        }
        /**
         * Collects destination group identifiers while walking a layout subtree.
         *
         * @param node root of the JavaFX or parsed document subtree
         * @param groups layout groups or pattern captures to apply
         */
        private static void collect(DockLayoutNode node, List<String> groups) {
            if (node instanceof DockGroupDefinition group) groups.add(group.getDestinationId());
            if (node instanceof DockSplitDefinition split) {
                collect(split.getFirst(), groups);
                collect(split.getSecond(), groups);
            }
        }
    }

    /**
     * Exposes observable status for bindings in archive window model.
     *
     * @return the observable status used by the view
     */
    StringProperty statusProperty();
    /**
     * Exposes observable busy for bindings in archive window model.
     *
     * @return the observable busy used by the view
     */
    SimpleBooleanProperty busyProperty();
    /**
     * Provides the commands bound to this archive window.
     *
     * @return the resulting entries keyed for lookup
     */
    Map<String, Command> windowCommands();
    /**
     * Connects the window's folder tree, trash control and docking pane to its model.
     *
     * @param folders folder names or records in the current scope
     * @param trash trash inventory or control used by the view
     * @param pane JavaFX container being configured
     */
    void configureWindow(TreeView<Folder> folders, Button trash, DockPane pane);
    /**
     * Rebuilds the recent archive or catalog menu from saved locations.
     *
     * @param recent recent locations supplied to the menu
     */
    void populateRecent(Menu recent);
    /** Detaches the model from controls owned by the closing window. */
    void releaseWindowControls();
}
