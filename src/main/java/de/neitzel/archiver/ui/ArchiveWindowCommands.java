package de.neitzel.archiver.ui;

import de.neitzel.fx.view.Command;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.beans.binding.BooleanExpression;
import javafx.beans.value.ObservableBooleanValue;

/** Availability of the commands declared in ArchiveWindow.fxml for one window. */
public final class ArchiveWindowCommands {
    private ArchiveWindowCommands() {}

    public static Map<String, Command> create(BooleanExpression busy, BooleanExpression browsingDuringScan,
            BooleanExpression archiveVisible, BooleanExpression canCloseArchive, BooleanExpression initialScan,
            BooleanExpression folderSelected, BooleanExpression canWrite, BooleanExpression entrySelected,
            BooleanExpression moveAllowed, Consumer<String> execute) {
        var commands = new LinkedHashMap<String, Command>();
        var idle = busy.not();
        var read = idle.or(browsingDuringScan);
        var archiveReady = idle.and(archiveVisible);
        var readEntry = read.and(entrySelected);
        var edit = idle.and(canWrite);
        var editEntry = edit.and(entrySelected);
        bind(commands, idle, execute, "open", "openReadOnly", "overview", "preferences");
        bind(commands, archiveReady.and(canCloseArchive), execute, "closeArchive");
        bind(commands, archiveReady, execute, "refresh", "rebuild", "trash");
        bind(commands, edit, execute, "importFile", "singleFile", "naming", "pending", "manageMail");
        bind(commands, archiveVisible.and(initialScan.not()), execute, "find");
        bind(commands, idle.and(folderSelected), execute, "rules");
        bind(commands, editEntry, execute, "tags", "duplicate");
        bind(commands, editEntry.and(moveAllowed), execute, "move");
        bind(commands, readEntry, execute, "showFile", "showPlace", "openFile");
        bind(commands, read.and(archiveVisible), execute, "slideshow");
        return Map.copyOf(commands);
    }

    private static void bind(Map<String, Command> commands, ObservableBooleanValue enabled,
            Consumer<String> execute, String... names) {
        for (var name : names) commands.put(name, new Command(enabled, () -> execute.accept(name)));
    }
}
