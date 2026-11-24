package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.ui.FolderViewSettings.StandardProfile;
import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.CommandBindings;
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

final class FolderViewControls implements AutoCloseable {
    private final DataGrid<?, ?> grid;
    private final FolderViewSettings settings;
    private final Consumer<Throwable> failure;
    private final FolderLayout defaults;
    private final Map<String, FolderLayout> builtIns;
    private final ComboBox<String> profiles;
    private final CommandBindings.Registration saveRegistration;
    private final CommandBindings.Registration clearRegistration;
    private final CommandBindings.Registration manageRegistration;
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
                       Button save, Button clear, Button manage, Consumer<Throwable> failure) {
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
                () -> !ready.get() || key.archive().isReadOnly(), ready, view));
        var canSave = Bindings.createBooleanBinding(this::canSave, ready, profiles.getEditor().textProperty(),
                profiles.valueProperty(), view, displayed);
        saveRegistration = CommandBindings.bind(save,
                new Command(canSave, () -> edit(() -> settings.save(key, editedProfile(), displayed.get()))));
        var canClear = Bindings.createBooleanBinding(() -> ready.get() && view.get().localLayout() != null, ready, view);
        clearRegistration = CommandBindings.bind(clear, new Command(canClear, () -> edit(() -> settings.remember(key, null))));

        manageRegistration = CommandBindings.bind(manage, new Command(view.isNotNull(), this::manageProfiles));

        settings.revisionProperty().addListener(settingsChanged);
        grid.committedRevisionProperty().addListener(layoutChanged);
        grid.columnVisibilityRevisionProperty().addListener(layoutChanged);
    }

    void show(LocalArchive archive, String folder, String mailRoot) {
        var next = new FolderViewSettings.FolderKey(archive, folder, mailRoot);
        if (next.equals(key)) return;
        key = next;
        view.set(null);
        sync();
    }

    private void select() {
        if (updatingCombo || !ready.get() || key.archive().isReadOnly()) return;
        String choice = profiles.getValue();
        if (choice != null && (choice.isEmpty() || profileLayout(view.get(), choice) != null)) {
            edit(() -> settings.select(key, choice));
        }
    }

    private String editedProfile() {
        return profileId(profiles.getEditor().getText().strip());
    }

    private String profileId(String text) {
        var selected = profiles.getValue();
        if (selected != null && title(selected).equals(text)) return selected;
        if (view.get() != null && view.get().profiles().containsKey(text)) return text;
        for (var profile : StandardProfile.values()) if (profile.title.equals(text)) return profile.id;
        return text;
    }

    private boolean canSave() {
        if (!ready.get() || key.archive().isReadOnly()) return false;
        String id = editedProfile();
        if (id.isEmpty()) return false;
        var saved = profileLayout(view.get(), id);
        return saved == null || !displayed.get().equals(saved);
    }

    private FolderLayout profileLayout(FolderViewSettings.View current, String id) {
        var saved = current.profiles().get(id);
        return saved == null ? builtIns.get(id) : saved.withMissingColumns(defaults);
    }

    private static String title(String id) {
        var standard = StandardProfile.of(id);
        return standard == null ? id : standard.title;
    }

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
            edit(() -> settings.delete(key, id));
            var updated = choices();
            profilesList.getItems().setAll(updated.subList(1, updated.size()));
            profilesList.getSelectionModel().select(view.get().profile());
            profilesList.refresh();
            updateAction.run();
        });
        updateAction.run();
        dialog.showAndWait();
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
        var baseline = profileLayout(view.get(), view.get().profile());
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
        manageRegistration.close();
    }
}
