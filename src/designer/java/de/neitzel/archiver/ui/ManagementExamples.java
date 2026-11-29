package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.archive.ArchiveDatabase.*;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import de.neitzel.archiver.core.LocalArchive.*;
import de.neitzel.fxdesigner.preview.*;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** Provides disposable management models and resources for the JavaFX designer. */
public final class ManagementExamples {
    /** Restricts construction to the static operations on this type. */
    private ManagementExamples() {}

    /** Provides editable account-management examples without connecting to a mail server. */
    public static final class Accounts implements PreviewProvider<MailAccountModel, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<MailAccountModel> modelType() { return MailAccountModel.class; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return the disposable session for the requested designer example
         */
        public PreviewSession<MailAccountModel, ViewDependencies> open(String id) {
            boolean busy = switch (id) {
                case "accounts-idle" -> false;
                case "accounts-busy" -> true;
                default -> throw new IllegalArgumentException(id);
            };
            var model = new AccountsModel();
            return new FormExample<>(model, MailControls.class, view -> {
                model.accounts.getItems().setAll(model.local, model.office);
                model.accounts.getSelectionModel().select(busy ? model.office : model.local);
                model.busy.set(busy);
                model.status.set(busy ? "Büro · Beispielabruf läuft" : "Bereit");
            }, model::detachAccounts);
        }
    }

    /** Simulated account state supporting the management preview. */
    private static final class AccountsModel extends MailAccountModel {
        /** Locally captured state or configuration. */
        final Account local = new Account(1, "Privat", Path.of("Post/Privat"));
        /** Sample account with a configured remote synchronization source. */
        final Account office = new Account(2, "Büro", Path.of("Post/Büro"));
        /** Example synchronization source selected for the office mail account. */
        final Source imap = new Source("office", new Profile("IMAP", "mail.example.invalid", "buero", "",
                993, "TLS", List.of("INBOX"), 30));
        /** Current synchronization permission stage of the sample office account. */
        Phase officePhase = Phase.DISABLED;

        /** {@inheritDoc} */
        @Override void selection() {
            var selected = account.get();
            describe(selected, office.equals(selected) ? imap : null,
                    office.equals(selected) ? officePhase : Phase.DISABLED, "Bereit");
        }
        /** {@inheritDoc} */
        @Override void perform(Action action) {
            officePhase = switch (action) {
                case ACTIVATE, REVOKE -> Phase.ENABLED;
                case VERIFY -> Phase.VERIFIED;
                case RELEASE -> Phase.RELEASED;
                default -> officePhase;
            };
            selection();
            status.set("Beispielaktion · " + action + (account.get() == null ? "" : " · " + account.get().name()));
        }
    }

    /** Provides retained sample entries for the archive trash preview. */
    public static final class Trash implements PreviewProvider<TrashPane.Session, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<TrashPane.Session> modelType() { return TrashPane.Session.class; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return the disposable session for the requested designer example
         */
        public PreviewSession<TrashPane.Session, ViewDependencies> open(String id) {
            var data = new TrashData();
            switch (id) {
                case "trash-full" -> data.populate();
                case "trash-empty" -> { }
                default -> throw new IllegalArgumentException(id);
            }
            var busy = new SimpleBooleanProperty(false);
            var model = new TrashPane.Session(busy, data);
            return new FormExample<>(model, TrashPane.Controller.class, form -> {
                var readonly = new javafx.scene.control.CheckBox("Schreibgeschützt");
                var working = new javafx.scene.control.CheckBox("Beschäftigt");
                readonly.setId("example-trash-readonly");
                working.setId("example-trash-busy");
                busy.bind(working.selectedProperty());
                data.update = snapshot -> form.update(snapshot, !readonly.isSelected());
                readonly.setOnAction(event -> data.refresh());
                data.action.setId("example-trash-action");
                ((VBox) form.items.getScene().getRoot()).getChildren().add(new javafx.scene.layout.HBox(8, working, readonly, data.action));
                data.refresh();
            }, busy::unbind);
        }
    }

    /** The main-window example keeps its deleted entries across repeated visits to the trash. */
    public static final class WindowTrash implements AutoCloseable {
        /** Sample data presented by the management view. */
        private final TrashData data = new TrashData();
        /** Dialog associated with the current view. */
        private Dialog<Void> dialog;

        /** Initializes the window trash for management preview. */
        public WindowTrash() { data.populate(); }

        /**
         * Shows or activates the example trash management window.
         *
         * @param owner JavaFX parent window for the dialog or failure alert
         * @param busy observable flag blocking conflicting actions while work is running
         * @param writable whether the current archive can persist changes
         */
        public void show(Window owner, ObservableBooleanValue busy, boolean writable) {
            if (dialog != null) {
                dialog.getDialogPane().getScene().getWindow().requestFocus();
                return;
            }
            var view = new TrashPane(busy, data);
            dialog = new Dialog<>();
            dialog.initOwner(owner);
            dialog.setTitle("Beispielpapierkorb");
            dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
            dialog.getDialogPane().setContent(new VBox(6, view, data.action));
            dialog.setOnHidden(event -> {
                view.close();
                data.update = null;
                dialog = null;
            });
            data.update = snapshot -> view.update(snapshot, writable);
            data.refresh();
            dialog.show();
        }

        /** {@inheritDoc} */
        @Override public void close() {
            if (dialog != null) dialog.close();
        }
    }

    /** In-memory trash inventory mutated by the designer's restore and delete commands. */
    private static final class TrashData implements TrashPane.Actions {
        /** Selected or retained items to process. */
        final List<TrashItem> items = new ArrayList<>();
        /** Files affected by the current selection or scan. */
        final List<Entry> files = new ArrayList<>();
        /** Control used to display or edit action in management preview. */
        final Label action = new Label();
        /** Callback receiving a refreshed snapshot of the simulated trash. */
        Consumer<Snapshot> update;
        /** When used by management preview. */
        static final Instant WHEN = Instant.parse("2026-11-25T09:00:00Z");

        /** Populates the simulated trash with sample files and folders. */
        void populate() {
            add("Belege", true, "Rechnung.pdf", "Lieferschein.md");
            add("Notiz.txt", false, "Notiz.txt");
        }
        /**
         * Adds a trash entry and its retained file descriptions to the preview.
         *
         * @param original original filename or entry before transformation
         * @param folder whether the simulated trash item represents a directory
         * @param names ordered names or patterns considered by the operation
         */
        void add(String original, boolean folder, String... names) {
            var item = new TrashItem(original, original, ".Trash/" + original, WHEN, folder, "TRASHED", "");
            items.add(item);
            for (var name : names) {
                var path = item.storagePath() + (folder ? "/" + name : "");
                files.add(new Entry(path, folder ? original : "", name, name.substring(name.lastIndexOf('.') + 1),
                        WHEN, true, path, List.of(), "", "", "", "", ""));
            }
        }
        /** Publishes a fresh snapshot of the simulated trash inventory. */
        void refresh() {
            update.accept(new Snapshot(List.of(), List.of(), 0, List.of(), Set.of(), files, items));
        }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param entry archive entry to inspect or modify
         */
        public void open(Entry entry) { action.setText("Öffnen · " + entry.name()); }
        /**
         * Simulates restoring the selected preview items and refreshes the inventory.
         *
         * @param selected value or rows currently selected
         */
        public void restore(List<TrashItem> selected) { remove("Wiederherstellen", selected); }
        /**
         * Simulates purging selected items and refreshes the preview inventory.
         *
         * @param selected value or rows currently selected
         */
        public void delete(List<TrashItem> selected) { remove("Löschen", selected); }
        /** Empties the sample trash inventory. */
        public void empty() { remove("Leeren", List.copyOf(items)); }
        /**
         * Removes the supplied items from the simulated inventory and reports the action.
         *
         * @param verb fixture protocol command to match
         * @param selected value or rows currently selected
         */
        void remove(String verb, List<TrashItem> selected) {
            items.removeAll(selected);
            files.removeIf(file -> selected.stream().anyMatch(item -> file.path().equals(item.storagePath())
                    || file.path().startsWith(item.storagePath() + "/")));
            action.setText(verb + " · " + String.join(", ", selected.stream().map(TrashItem::originalPath).toList()));
            refresh();
        }
    }
}
