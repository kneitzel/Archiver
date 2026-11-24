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
    /** Routes documents to their named group, or to the first central group after a rename. */
    record Destinations(String documents, String details) {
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
        private static void collect(DockLayoutNode node, List<String> groups) {
            if (node instanceof DockGroupDefinition group) groups.add(group.getDestinationId());
            if (node instanceof DockSplitDefinition split) {
                collect(split.getFirst(), groups);
                collect(split.getSecond(), groups);
            }
        }
    }

    StringProperty statusProperty();
    SimpleBooleanProperty busyProperty();
    Map<String, Command> windowCommands();
    void configureWindow(TreeView<Folder> folders, Button trash, DockPane pane);
    void populateRecent(Menu recent);
    void releaseWindowControls();
}
