package de.neitzel.archiver.ui;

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

public final class ManagementExamples {
    private ManagementExamples() {}

    public static final class Accounts implements PreviewProvider<MailAccountModel, ApplicationContext> {
        public Class<MailAccountModel> modelType() { return MailAccountModel.class; }
        public PreviewSession<MailAccountModel, ApplicationContext> open(String id) {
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

    private static final class AccountsModel extends MailAccountModel {
        final Account local = new Account(1, "Privat", Path.of("Post/Privat"));
        final Account office = new Account(2, "Büro", Path.of("Post/Büro"));
        final Source imap = new Source("office", new Profile("IMAP", "mail.example.invalid", "buero", "",
                993, "TLS", List.of("INBOX"), 30));
        Phase officePhase = Phase.DISABLED;

        @Override void selection() {
            var selected = account.get();
            describe(selected, office.equals(selected) ? imap : null,
                    office.equals(selected) ? officePhase : Phase.DISABLED, "Bereit");
        }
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

    public static final class Trash implements PreviewProvider<TrashPane.Session, ApplicationContext> {
        public Class<TrashPane.Session> modelType() { return TrashPane.Session.class; }
        public PreviewSession<TrashPane.Session, ApplicationContext> open(String id) {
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
        private final TrashData data = new TrashData();
        private Dialog<Void> dialog;

        public WindowTrash() { data.populate(); }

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

        @Override public void close() {
            if (dialog != null) dialog.close();
        }
    }

    private static final class TrashData implements TrashPane.Actions {
        final List<TrashItem> items = new ArrayList<>();
        final List<Entry> files = new ArrayList<>();
        final Label action = new Label();
        Consumer<Snapshot> update;
        static final Instant WHEN = Instant.parse("2026-11-25T09:00:00Z");

        void populate() {
            add("Belege", true, "Rechnung.pdf", "Lieferschein.md");
            add("Notiz.txt", false, "Notiz.txt");
        }
        void add(String original, boolean folder, String... names) {
            var item = new TrashItem(original, original, ".Trash/" + original, WHEN, folder, "TRASHED", "");
            items.add(item);
            for (var name : names) {
                var path = item.storagePath() + (folder ? "/" + name : "");
                files.add(new Entry(path, folder ? original : "", name, name.substring(name.lastIndexOf('.') + 1),
                        WHEN, true, path, List.of(), "", "", "", "", ""));
            }
        }
        void refresh() {
            update.accept(new Snapshot(List.of(), List.of(), 0, List.of(), Set.of(), files, items));
        }
        public void open(Entry entry) { action.setText("Öffnen · " + entry.name()); }
        public void restore(List<TrashItem> selected) { remove("Wiederherstellen", selected); }
        public void delete(List<TrashItem> selected) { remove("Löschen", selected); }
        public void empty() { remove("Leeren", List.copyOf(items)); }
        void remove(String verb, List<TrashItem> selected) {
            items.removeAll(selected);
            files.removeIf(file -> selected.stream().anyMatch(item -> file.path().equals(item.storagePath())
                    || file.path().startsWith(item.storagePath() + "/")));
            action.setText(verb + " · " + String.join(", ", selected.stream().map(TrashItem::originalPath).toList()));
            refresh();
        }
    }
}
