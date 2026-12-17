package de.neitzel.archiver.ui;

import de.neitzel.fx.view.Command;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.beans.binding.BooleanExpression;
import javafx.beans.value.ObservableBooleanValue;

/** Availability of the commands declared in ArchiveWindow.fxml for one window. */
public final class ArchiveWindowCommands {
    /** Restricts construction to the static operations on this type. */
    private ArchiveWindowCommands() {}

    /**
     * Builds the window command map with availability bound to the current session state.
     *
     * @param busy observable flag blocking conflicting actions while work is running
     * @param browsingDuringScan whether folder browsing is available before inventory completion
     * @param archiveVisible observable flag indicating that this window displays an archive
     * @param canCloseArchive whether the current archive session can be closed
     * @param initialScan whether this is the first inventory scan after opening
     * @param folderSelected whether the folder navigator has an active selection
     * @param canWrite whether the active archive allows persistent changes
     * @param entrySelected whether an actionable document is selected
     * @param moveAllowed whether the selected paths can be relocated
     * @param execute callback invoked for an enabled command
     * @return the resulting entries keyed for lookup
     */
    public static Map<String, Command> create(BooleanExpression busy, BooleanExpression browsingDuringScan,
            BooleanExpression archiveVisible, BooleanExpression canCloseArchive, BooleanExpression initialScan,
            BooleanExpression folderSelected, BooleanExpression canWrite, BooleanExpression entrySelected,
            BooleanExpression moveAllowed, Consumer<String> execute) {
        var commands = new LinkedHashMap<String, Command>();
        var idle = busy.not();
        var read = idle;
        var archiveReady = idle.and(archiveVisible).and(browsingDuringScan.not());
        var readEntry = read.and(entrySelected);
        var edit = archiveReady.and(canWrite).and(initialScan.not());
        var editEntry = edit.and(entrySelected);
        bind(commands, new javafx.beans.property.SimpleBooleanProperty(true), execute, "open", "openReadOnly", "overview", "preferences", "about");
        bind(commands, canCloseArchive, execute, "closeArchive");
        bind(commands, archiveReady, execute, "refresh", "rebuild");
        bind(commands, archiveReady.and(initialScan.not()), execute, "trash");
        bind(commands, archiveVisible.and(idle).and(canWrite), execute, "importFile", "singleFile");
        bind(commands, edit, execute, "naming", "pending", "manageMail");
        bind(commands, archiveVisible, execute, "find");
        bind(commands, archiveReady.and(initialScan.not()).and(folderSelected), execute, "rules");
        bind(commands, idle.and(canWrite).and(initialScan.not()).and(entrySelected), execute, "tags");
        bind(commands, editEntry, execute, "duplicate");
        bind(commands, editEntry.and(moveAllowed), execute, "move");
        bind(commands, readEntry, execute, "showFile", "showPlace", "openFile");
        bind(commands, read.and(archiveVisible), execute, "slideshow");
        return Map.copyOf(commands);
    }

    /**
     * Registers command names with their shared enabled condition and action dispatcher.
     *
     * @param commands command definitions available to the view
     * @param enabled condition under which the command can run
     * @param execute callback invoked for an enabled command
     * @param names ordered names or patterns considered by the operation
     */
    private static void bind(Map<String, Command> commands, ObservableBooleanValue enabled,
            Consumer<String> execute, String... names) {
        for (var name : names) commands.put(name, new Command(enabled, () -> execute.accept(name)));
    }
}
