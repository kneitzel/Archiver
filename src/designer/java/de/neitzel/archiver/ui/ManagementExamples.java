package de.neitzel.archiver.ui;

import de.neitzel.archiver.archive.ArchiveDatabase.*;
import de.neitzel.archiver.archive.MailAccounts.Phase;
import de.neitzel.archiver.core.LocalArchive.*;
import de.neitzel.fxdesigner.preview.*;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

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
            var model = new TrashPane.Session(new SimpleBooleanProperty(false), data);
            return new FormExample<>(model, TrashPane.Controller.class, form -> {
                data.form = form;
                data.action.setId("example-trash-action");
                ((VBox) form.items.getScene().getRoot()).getChildren().add(data.action);
                data.refresh();
            }, () -> {});
        }
    }

    private static final class TrashData implements TrashPane.Actions {
        final List<TrashItem> items = new ArrayList<>();
        final List<Entry> files = new ArrayList<>();
        final Label action = new Label();
        TrashPane.Controller form;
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
            form.update(new Snapshot(List.of(), List.of(), 0, List.of(), Set.of(), files, items), true);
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
