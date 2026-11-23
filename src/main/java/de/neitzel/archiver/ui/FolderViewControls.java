package de.neitzel.archiver.ui;

import de.neitzel.fx.view.DataGrid;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.Separator;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;

final class FolderViewControls implements AutoCloseable {
    private final DataGrid<?, ?> grid;
    private final FolderViewSettings settings;
    private final Consumer<Throwable> failure;
    private final FolderLayout defaults;
    private final ComboBox<String> profiles = new ComboBox<>();
    private final Button save = ArchiveIcons.SAVE.button("Anzeigeprofil speichern");
    private final Button clear = ArchiveIcons.CLEAR.button("Lokale Anzeigeänderungen zurücksetzen");
    private final ChangeListener<Number> settingsChanged = (observable, before, after) -> scheduleSync();
    private FolderViewSettings.FolderKey key;
    private FolderViewSettings.View view;
    private FolderLayout displayed;
    private FolderLayout restoring;
    private boolean syncQueued;
    private boolean updatingCombo;
    private boolean closed;
    private long restoreSequence;

    FolderViewControls(DataGrid<?, ?> grid, FolderViewSettings settings, ToolBar toolbar,
                       Consumer<Throwable> failure) {
        this.grid = grid;
        this.settings = settings;
        this.failure = failure;
        displayed = defaults = FolderLayout.capture(grid);

        profiles.setId("folder-view-profile");
        profiles.setEditable(true);
        profiles.setPrefWidth(178);
        profiles.setPromptText("Anzeigeprofil");
        profiles.setAccessibleText("Anzeigeprofil auswählen oder einen Namen eingeben");
        profiles.setTooltip(new Tooltip("Anzeigeprofil auswählen oder einen Namen eingeben"));
        profiles.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                setText(empty || name == null ? null : name.isEmpty() ? "Profil erben" : name);
            }
        });
        profiles.setOnAction(event -> select());
        profiles.getEditor().textProperty().addListener((observable, before, after) -> updateButtons());
        save.setId("save-folder-view-profile");
        save.setOnAction(event -> edit(() -> settings.save(key, name(), displayed)));
        clear.setId("clear-folder-view-layout");
        clear.setOnAction(event -> edit(() -> settings.remember(key, null)));
        toolbar.getItems().addAll(new Separator(), profiles, save, clear);
        updateButtons();

        settings.revisionProperty().addListener(settingsChanged);
        grid.committedRevisionProperty().addListener((observable, before, after) -> remember());
        grid.columnVisibilityRevisionProperty().addListener((observable, before, after) -> remember());
    }

    void show(Path archive, String folder) {
        var next = new FolderViewSettings.FolderKey(archive, folder);
        if (next.equals(key)) return;
        key = next;
        view = null;
        sync();
    }

    private void select() {
        if (updatingCombo || key == null || view == null) return;
        String choice = profiles.getValue();
        if (choice != null && (choice.isEmpty() || view.profiles().containsKey(choice))) {
            edit(() -> settings.select(key, choice));
        }
    }

    private String name() {
        return profiles.getEditor().getText().strip();
    }

    private void updateButtons() {
        boolean ready = key != null && view != null && restoring == null;
        profiles.setDisable(!ready);
        clear.setDisable(!ready || view.localLayout() == null);
        var name = name();
        save.setDisable(!ready || name.isEmpty() || !canSave(name));
    }

    private boolean canSave(String name) {
        var saved = view.profiles().get(name);
        return saved == null || view.localLayout() != null && !displayed.equals(saved);
    }

    private void scheduleSync() {
        if (closed || key == null || syncQueued) return;
        syncQueued = true;
        Platform.runLater(() -> {
            syncQueued = false;
            if (!closed) sync();
        });
    }

    private void sync() {
        try {
            var previous = view;
            var current = settings.view(key);
            view = current;
            var names = new ArrayList<String>();
            names.add("");
            current.profiles().keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).forEach(names::add);
            updatingCombo = true;
            try {
                if (!profiles.getItems().equals(names)) profiles.getItems().setAll(names);
                if (previous == null || !previous.profile().equals(current.profile())) {
                    profiles.setValue(current.profile());
                    profiles.getEditor().setText(current.profile());
                }
            } finally {
                updatingCombo = false;
            }
            var layout = current.localLayout() != null ? current.localLayout()
                    : current.profileLayout() != null ? current.profileLayout() : defaults;
            var requested = grid.stateProperty().get().requested();
            if (!layout.equals(restoring == null ? displayed : restoring)
                    || previous == null && !layout.matchesQueryLayout(requested)) {
                restore(layout);
            }
        } catch (IOException invalid) {
            failure.accept(invalid);
        }
        updateButtons();
    }

    private void restore(FolderLayout layout) {
        restoring = layout;
        long sequence = ++restoreSequence;
        // Item changes in the same FX turn may start a new query, so apply after rendering the folder.
        Platform.runLater(() -> {
            if (closed || sequence != restoreSequence) return;
            CompletionStage<Void> result;
            try {
                result = grid.restoreSetupAsync(layout.setupFor(grid.snapshotSetup()));
            } catch (RuntimeException invalidLayout) {
                finishRestore(invalidLayout);
                return;
            }
            long generation = grid.stateProperty().get().generation();
            result.whenComplete((ignored, error) -> Platform.runLater(() -> {
                if (closed || sequence != restoreSequence) return;
                if (error instanceof CancellationException && grid.stateProperty().get().generation() != generation) {
                    restore(layout);
                    return;
                }
                if (error == null) layout.applyVisibility(grid);
                finishRestore(error);
            }));
        });
    }

    private void finishRestore(Throwable error) {
        displayed = FolderLayout.capture(grid);
        restoring = null;
        updateButtons();
        if (error != null && !(error instanceof CancellationException)) failure.accept(error);
    }

    private void remember() {
        if (closed || key == null || view == null || restoring != null) return;
        var layout = FolderLayout.capture(grid);
        if (layout.equals(displayed)) return;
        var baseline = view.profileLayout() == null ? defaults : view.profileLayout();
        displayed = layout;
        edit(() -> settings.remember(key, layout.equals(baseline) ? null : layout));
    }

    @FunctionalInterface
    private interface Edit {
        void apply() throws IOException;
    }

    private void edit(Edit operation) {
        try {
            operation.apply();
            sync();
        } catch (IOException error) {
            failure.accept(error);
        }
    }

    @Override public void close() {
        closed = true;
        settings.revisionProperty().removeListener(settingsChanged);
    }
}
