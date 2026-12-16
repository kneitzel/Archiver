package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.ui.FolderViewSettings.StandardProfile;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.DataGrid;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.util.StringConverter;

/** Edits saved grid profiles and coordinates restoration when the selected folder changes. */
final class FolderViewControls implements AutoCloseable {
    /** DataGrid displaying the current archive result set. */
    private final DataGrid<?, ?> grid;
    /** Configuration values used for the operation. */
    private final FolderViewSettings settings;
    /** Error to report or callback receiving a failure. */
    private final Consumer<Throwable> failure;
    /** Initial grid presentation used when no saved profile applies. */
    private final FolderLayout defaults;
    /** Lookup of built ins maintained by folder view controls. */
    private final Map<String, FolderLayout> builtIns;
    /** Control used to display or edit profiles in folder view controls. */
    private final ComboBox<String> profiles;
    /** Command for the save profile action in folder view controls. */
    final Command saveProfile;
    /** Command for the clear layout action in folder view controls. */
    final Command clearLayout;
    /** Command for the manage profiles action in folder view controls. */
    final Command manageProfiles;
    /** Listener that captures an edited grid layout. */
    private final ChangeListener<Number> layoutChanged = (property, before, after) -> remember();
    /** Observable view used by folder view controls. */
    private final ObjectProperty<FolderViewSettings.View> view = new SimpleObjectProperty<>();
    /** Message selected for presentation in the reader. */
    private final ObjectProperty<FolderLayout> displayed = new SimpleObjectProperty<>();
    /** Observable restoring used by folder view controls. */
    private final ObjectProperty<FolderLayout> restoring = new SimpleObjectProperty<>();
    /** True once a folder view is assigned and its saved layout has finished restoring. */
    private final BooleanBinding layoutReady = view.isNotNull().and(restoring.isNull());
    /** Listener that reloads the presentation when profile settings change. */
    private final ChangeListener<Number> settingsChanged = (observable, before, after) -> scheduleSync();
    /** Lookup key within the current collection or archive. */
    private FolderViewSettings.FolderKey key;
    /** Whether sync queued applies to the current folder view controls. */
    private boolean syncQueued;
    /** Whether updating combo applies to the current folder view controls. */
    private boolean updatingCombo;
    /** Whether closed applies to the current folder view controls. */
    private boolean closed;
    /** Generation used to ignore obsolete deferred layout restorations. */
    private long restoreSequence;
    /** Prevents a slow response from replacing a newer choice. */
    private long request;
    /** Coalesced local layout persistence. */
    private final Map<FolderViewSettings.FolderKey, Edit> pending = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Initializes the folder view controls with the supplied grid.
     *
     * @param grid DataGrid whose presentation or selection is accessed
     * @param settings configuration values used for the operation
     * @param profiles named grid layouts available for assignment to a folder
     * @param failure error to report or callback receiving a failure
     */
    FolderViewControls(DataGrid<?, ?> grid, FolderViewSettings settings, ComboBox<String> profiles,
                       Consumer<Throwable> failure) {
        this.grid = grid;
        this.settings = settings;
        this.failure = failure;
        this.profiles = profiles;
        defaults = FolderLayout.capture(grid);
        builtIns = Map.of(StandardProfile.STANDARD.id, defaults,
                StandardProfile.EMAIL.id, defaults.mailProfile("mailFrom"),
                StandardProfile.SENT.id, defaults.mailProfile("mailTo"));
        displayed.set(defaults);
        profiles.setTooltip(new Tooltip("Anzeigeprofil auswählen oder einen Namen eingeben"));
        profiles.setConverter(new StringConverter<>() {
            @Override public String toString(String id) { return id == null ? "" : title(id); }
            @Override public String fromString(String text) { return profileId(text.strip()); }
        });
        profiles.setCellFactory(list -> profileCell());
        profiles.getItems().setAll(choices());
        profiles.setOnAction(event -> select());
        profiles.disableProperty().bind(Bindings.createBooleanBinding(
                () -> !layoutReady.get() || key.archive().isReadOnly(), layoutReady, view));
        var canSave = Bindings.createBooleanBinding(this::canSave, layoutReady, profiles.getEditor().textProperty(),
                profiles.valueProperty(), view, displayed);
        saveProfile = new Command(canSave, () -> {
            var target = key;
            var id = editedProfile();
            var layout = displayed.get();
            var profilesCopy = new java.util.LinkedHashMap<>(view.get().profiles());
            profilesCopy.put(id, layout);
            apply(new FolderViewSettings.View(profilesCopy, id, null));
            edit(() -> settings.save(target, id, layout));
        });
        var canClear = Bindings.createBooleanBinding(() -> layoutReady.get() && view.get().localLayout() != null, layoutReady, view);
        clearLayout = new Command(canClear, () -> rememberLayout(null));

        manageProfiles = new Command(view.isNotNull(), this::manageProfiles);

        settings.revisionProperty().addListener(settingsChanged);
        grid.committedRevisionProperty().addListener(layoutChanged);
        grid.columnVisibilityRevisionProperty().addListener(layoutChanged);
    }

    /**
     * Exposes observable ready for bindings in folder view controls.
     *
     * @return the observable ready used by the view
     */
    BooleanBinding readyProperty() { return layoutReady; }

    /**
     * Selects the archive and folder whose display settings are being edited.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param folder folder within the current archive or mailbox scope
     * @param mailRoot archive-relative root of the mail account containing the folder
     */
    void show(LocalArchive archive, String folder, String mailRoot) {
        var next = new FolderViewSettings.FolderKey(archive, folder, mailRoot);
        if (next.equals(key)) return;
        key = next;
        restoreSequence++;
        restoring.set(null);
        view.set(null);
        sync();
    }

    /** Applies the selected profile after the controls have finished restoring. */
    private void select() {
        if (updatingCombo || !layoutReady.get() || key.archive().isReadOnly()) return;
        String choice = profiles.getValue();
        if (choice != null && (choice.isEmpty() || profileLayout(view.get(), choice) != null)) {
            var target = key;
            edit(() -> settings.select(target, choice));
        }
    }

    /**
     * Obtains the profile currently being edited.
     *
     * @return the profile currently being edited
     */
    private String editedProfile() {
        return profileId(profiles.getEditor().getText().strip());
    }

    /**
     * Resolves the identifier of the selected or edited presentation profile.
     *
     * @param text text to parse, index or display
     * @return value or rows currently selected
     */
    private String profileId(String text) {
        var selected = profiles.getValue();
        if (selected != null && title(selected).equals(text)) return selected;
        if (view.get() != null && view.get().profiles().containsKey(text)) return text;
        for (var profile : StandardProfile.values()) if (profile.title.equals(text)) return profile.id;
        return text;
    }

    /**
     * Checks that the profile draft can be persisted.
     *
     * @return true when the current profile can be saved
     */
    private boolean canSave() {
        if (!layoutReady.get() || key.archive().isReadOnly()) return false;
        String id = editedProfile();
        if (id.isEmpty()) return false;
        var saved = profileLayout(view.get(), id);
        return saved == null || !displayed.get().equals(saved);
    }

    /**
     * Resolves the saved layout or its built-in default by identifier.
     *
     * @param current state or entry presently selected
     * @param id identifier used to look up the corresponding record
     * @return the saved layout or its built-in default by identifier
     */
    private FolderLayout profileLayout(FolderViewSettings.View current, String id) {
        var saved = current.profiles().get(id);
        return saved == null ? builtIns.get(id) : saved.withMissingColumns(defaults);
    }

    /**
     * Formats the display title of a built-in or named profile.
     *
     * @param id identifier used to look up the corresponding record
     * @return the display title of a built-in or named profile
     */
    private static String title(String id) {
        var standard = StandardProfile.of(id);
        return standard == null ? id : standard.title;
    }

    /**
     * Builds the list of selectable profiles for the current archive.
     *
     * @return ordered names or patterns considered by the operation
     */
    private List<String> choices() {
        var names = new ArrayList<String>();
        names.add("");
        var saved = view.get() == null ? Map.<String, FolderLayout>of() : view.get().profiles();
        for (var profile : StandardProfile.values()) {
            if (!saved.containsKey(profile.id)) names.add(profile.id);
        }
        saved.keySet().stream().sorted(java.util.Comparator.comparing(FolderViewControls::title,
                String.CASE_INSENSITIVE_ORDER)).forEach(names::add);
        return names;
    }

    /**
     * Creates the cell used to display a folder profile choice.
     *
     * @return cell displaying a standard or user-defined profile title
     */
    private ListCell<String> profileCell() {
        return new ListCell<>() {
            @Override protected void updateItem(String id, boolean empty) {
                super.updateItem(id, empty);
                if (empty || id == null) {
                    setText(null);
                } else if (id.isEmpty()) {
                    setText("Profil erben");
                } else if (StandardProfile.of(id) != null && (view.get() == null || !view.get().profiles().containsKey(id))) {
                    setText(title(id) + " · Standardprofil");
                } else {
                    setText(title(id) + " · Eigenes Profil");
                }
            }
        };
    }

    /** Opens management actions for saved grid profiles. */
    private void manageProfiles() {
        var dialog = new Dialog<Void>();
        dialog.initOwner(grid.getScene().getWindow());
        dialog.setTitle("Anzeigeprofile verwalten");
        var profilesList = new ListView<String>();
        profilesList.setId("archive-display-profiles");
        profilesList.setCellFactory(list -> profileCell());
        var choices = choices();
        profilesList.getItems().setAll(choices.subList(1, choices.size()));
        profilesList.getSelectionModel().select(view.get().profile());
        profilesList.setPrefSize(360, 260);
        dialog.getDialogPane().setContent(profilesList);
        var action = new ButtonType("Profil löschen", ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().setAll(action, ButtonType.CLOSE);
        var change = (Button) dialog.getDialogPane().lookupButton(action);
        Runnable updateAction = () -> {
            var id = profilesList.getSelectionModel().getSelectedItem();
            change.setText(StandardProfile.of(id) == null ? "Profil löschen" : "Auf Standard zurücksetzen");
            change.setDisable(key.archive().isReadOnly() || id == null || !view.get().profiles().containsKey(id));
        };
        profilesList.getSelectionModel().selectedItemProperty().addListener((observable, before, after) -> updateAction.run());
        change.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            event.consume();
            var id = profilesList.getSelectionModel().getSelectedItem();
            if (id == null) return;
            var confirm = new Alert(Alert.AlertType.CONFIRMATION,
                    change.getText() + " · " + title(id) + "?", ButtonType.OK, ButtonType.CANCEL);
            confirm.initOwner(dialog.getDialogPane().getScene().getWindow());
            if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
            var target = key;
            var copy = new java.util.LinkedHashMap<>(view.get().profiles());
            copy.remove(id);
            view.set(new FolderViewSettings.View(copy, view.get().profile(), view.get().localLayout()));
            edit(() -> settings.delete(target, id));
            var updated = choices();
            profilesList.getItems().setAll(updated.subList(1, updated.size()));
            profilesList.getSelectionModel().select(view.get().profile());
            profilesList.refresh();
            updateAction.run();
        });
        updateAction.run();
        dialog.showAndWait();
    }

    /** Schedules a refresh after pending JavaFX property changes settle. */
    private void scheduleSync() {
        if (closed || key == null || syncQueued) return;
        syncQueued = true;
        Platform.runLater(() -> {
            syncQueued = false;
            if (!closed) sync();
        });
    }

    /** Refreshes controls from the current stored folder settings. */
    private void sync() {
        var target = key;
        long sequence = ++request;
        settings.worker.execute(() -> {
            try {
                var current = settings.cachedView(target);
                Platform.runLater(() -> {
                    if (!closed && sequence == request && target.equals(key)) apply(current);
                });
            } catch (IOException invalid) {
                Platform.runLater(() -> { if (!closed && sequence == request) failure.accept(invalid); });
            }
        });
    }

    /** Updates only controls for the currently selected folder.
     * @param current resolved or optimistically edited layout
     */
    private void apply(FolderViewSettings.View current) {
        var previous = view.get();
        view.set(current);
        var names = choices();
        updatingCombo = true;
        try {
            if (!profiles.getItems().equals(names)) profiles.getItems().setAll(names);
            boolean categoryChanged = previous != null
                    && !previous.profiles().keySet().equals(current.profiles().keySet());
            if (categoryChanged) profiles.setCellFactory(list -> profileCell());
            if (previous == null || !Objects.equals(profiles.getValue(), current.profile())) {
                profiles.setValue(current.profile());
                profiles.getEditor().setText(title(current.profile()));
            }
        } finally {
            updatingCombo = false;
        }
        var layout = current.localLayout() != null ? current.localLayout().withMissingColumns(defaults)
                : profileLayout(current, current.profile());
        var requested = grid.stateProperty().get().requested();
        if (!layout.equals(restoring.get() == null ? displayed.get() : restoring.get())
                || previous == null && !layout.matchesQueryLayout(requested)) {
            restore(layout);
        }
    }

    /**
     * Restores the requested layout after any pending grid updates.
     *
     * @param layout grid presentation to capture or restore
     */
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

    /**
     * Completes application of the saved grid layout.
     *
     * @param error diagnostic retained for presentation or retry
     */
    private void finishRestore(Throwable error) {
        displayed.set(FolderLayout.capture(grid));
        restoring.set(null);
        if (error != null && !(error instanceof CancellationException)) failure.accept(error);
    }

    /** Captures the current folder layout when the controls are ready. */
    private void remember() {
        if (closed || !layoutReady.get()) return;
        var layout = FolderLayout.capture(grid);
        if (layout.equals(displayed.get())) return;
        var baseline = profileLayout(view.get(), view.get().profile());
        displayed.set(layout);
        rememberLayout(layout.equals(baseline) ? null : layout);
    }

    /** Persists the most recent local override, keeping updates ordered with named profile changes.
     * @param layout override or null for inherited layout
     */
    private void rememberLayout(FolderLayout layout) {
        var target = key;
        apply(new FolderViewSettings.View(view.get().profiles(), view.get().profile(), layout));
        Edit update = () -> settings.remember(target, layout);
        pending.put(target, update);
        edit(() -> {
            if (pending.remove(target, update)) update.apply();
        });
    }

    /** Persistent change to the selected folder profile. */
    @FunctionalInterface
    private interface Edit {
        /**
         * Applies the requested change to the saved folder settings.
         *
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        void apply() throws IOException;
    }

    /**
     * Runs the profile edit and refreshes controls or reports the failure.
     *
     * @param operation operation to run or journal entry to recover
     */
    private void edit(Edit operation) {
        ++request;
        settings.worker.execute(() -> {
            try {
                operation.apply();
            } catch (IOException error) {
                Platform.runLater(() -> {
                    if (!closed) {
                        failure.accept(error);
                        sync();
                    }
                });
            }
        });
    }

    /** {@inheritDoc} */
    @Override public void close() {
        closed = true;
        settings.revisionProperty().removeListener(settingsChanged);
        grid.committedRevisionProperty().removeListener(layoutChanged);
        grid.columnVisibilityRevisionProperty().removeListener(layoutChanged);
        profiles.disableProperty().unbind();
        profiles.setOnAction(null);
        view.set(null);
    }
}
