package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.CommandBindings;
import de.neitzel.fx.view.DataGrid;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;

final class FolderViewControls implements AutoCloseable {
    private final DataGrid<?, ?> grid;
    private final FolderViewSettings settings;
    private final Consumer<Throwable> failure;
    private final FolderLayout defaults;
    private final ComboBox<String> profiles;
    private final CommandBindings.Registration saveRegistration;
    private final CommandBindings.Registration clearRegistration;
    private final ChangeListener<Number> layoutChanged = (property, before, after) -> remember();
    private final ObjectProperty<FolderViewSettings.View> view = new SimpleObjectProperty<>();
    private final ObjectProperty<FolderLayout> displayed = new SimpleObjectProperty<>();
    private final ObjectProperty<FolderLayout> restoring = new SimpleObjectProperty<>();
    private final BooleanBinding ready = view.isNotNull().and(restoring.isNull());
    private final ChangeListener<Number> settingsChanged = (observable, before, after) -> scheduleSync();
    private FolderViewSettings.FolderKey key;
    private boolean syncQueued;
    private boolean updatingCombo;
    private boolean closed;
    private long restoreSequence;

    FolderViewControls(DataGrid<?, ?> grid, FolderViewSettings settings, ComboBox<String> profiles,
                       Button save, Button clear, Consumer<Throwable> failure) {
        this.grid = grid;
        this.settings = settings;
        this.failure = failure;
        this.profiles = profiles;
        defaults = FolderLayout.capture(grid);
        displayed.set(defaults);
        profiles.setTooltip(new Tooltip("Anzeigeprofil auswählen oder einen Namen eingeben"));
        profiles.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                setText(empty || name == null ? null : name.isEmpty() ? "Profil erben" : name);
            }
        });
        profiles.setOnAction(event -> select());
        profiles.disableProperty().bind(Bindings.createBooleanBinding(
                () -> !ready.get() || key.archive().isReadOnly(), ready, view));
        var canSave = Bindings.createBooleanBinding(this::canSave, ready, profiles.getEditor().textProperty(),
                view, displayed);
        saveRegistration = CommandBindings.bind(save,
                new Command(canSave, () -> edit(() -> settings.save(key, name(), displayed.get()))));
        var canClear = Bindings.createBooleanBinding(() -> ready.get() && view.get().localLayout() != null, ready, view);
        clearRegistration = CommandBindings.bind(clear, new Command(canClear, () -> edit(() -> settings.remember(key, null))));

        settings.revisionProperty().addListener(settingsChanged);
        grid.committedRevisionProperty().addListener(layoutChanged);
        grid.columnVisibilityRevisionProperty().addListener(layoutChanged);
    }

    void show(LocalArchive archive, String folder) {
        var next = new FolderViewSettings.FolderKey(archive, folder);
        if (next.equals(key)) return;
        key = next;
        view.set(null);
        sync();
    }

    private void select() {
        if (updatingCombo || !ready.get() || key.archive().isReadOnly()) return;
        String choice = profiles.getValue();
        if (choice != null && (choice.isEmpty() || view.get().profiles().containsKey(choice))) {
            edit(() -> settings.select(key, choice));
        }
    }

    private String name() {
        return profiles.getEditor().getText().strip();
    }

    private boolean canSave() {
        String name = name();
        if (!ready.get() || key.archive().isReadOnly() || name.isEmpty()) return false;
        var current = view.get();
        var saved = current.profiles().get(name);
        return saved == null || current.localLayout() != null && !displayed.get().equals(saved);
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
            var previous = view.get();
            var current = settings.view(key);
            view.set(current);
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
            if (!layout.equals(restoring.get() == null ? displayed.get() : restoring.get())
                    || previous == null && !layout.matchesQueryLayout(requested)) {
                restore(layout);
            }
        } catch (IOException invalid) {
            failure.accept(invalid);
        }
    }

    private void restore(FolderLayout layout) {
        restoring.set(layout);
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
        displayed.set(FolderLayout.capture(grid));
        restoring.set(null);
        if (error != null && !(error instanceof CancellationException)) failure.accept(error);
    }

    private void remember() {
        if (closed || !ready.get()) return;
        var layout = FolderLayout.capture(grid);
        if (layout.equals(displayed.get())) return;
        var baseline = view.get().profileLayout() == null ? defaults : view.get().profileLayout();
        displayed.set(layout);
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
        grid.committedRevisionProperty().removeListener(layoutChanged);
        grid.columnVisibilityRevisionProperty().removeListener(layoutChanged);
        profiles.disableProperty().unbind();
        profiles.setOnAction(null);
        saveRegistration.close();
        clearRegistration.close();
    }
}
