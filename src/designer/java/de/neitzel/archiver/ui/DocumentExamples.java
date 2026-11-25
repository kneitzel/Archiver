package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Subscription;

/** The same two documents back the individual forms and the archive window. */
public final class DocumentExamples {
    private DocumentExamples() {}

    enum Sample {
        INVOICE("Rechnung.html", "Rechnung RE-042", "Büromaterial · 48,00 €", "Beleg offen"),
        DELIVERY("Lieferschein.html", "Lieferschein LS-018", "Wareneingang · 3 Archivkartons", "Beleg geprüft");

        final String name, heading, body, tag;
        Sample(String name, String heading, String body, String tag) {
            this.name = name;
            this.heading = heading;
            this.body = body;
            this.tag = tag;
        }

        Path write(Path directory) throws IOException {
            return Files.writeString(directory.resolve(name),
                    "<!doctype html><meta charset='utf-8'><h1>" + heading + "</h1><p>" + body + "</p>");
        }

        Entry entry() {
            return new Entry(name, "", name, "html", Instant.parse("2026-11-24T09:00:00Z"),
                    true, name, List.of(tag), "", "", null, "Indiziert", "");
        }
    }

    static Entry changeTag(Entry entry, String tag, boolean add) {
        var tags = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        tags.addAll(entry.tags());
        if (add) tags.add(tag); else tags.remove(tag);
        return entry.withTags(List.copyOf(tags));
    }

    public static final class Html implements PreviewProvider<HtmlDocumentForm.Model, ApplicationContext> {
        public Class<HtmlDocumentForm.Model> modelType() { return HtmlDocumentForm.Model.class; }
        public PreviewSession<HtmlDocumentForm.Model, ApplicationContext> open(String id) throws IOException {
            var sample = switch (id) {
                case "html-invoice" -> Sample.INVOICE;
                case "html-delivery" -> Sample.DELIVERY;
                default -> throw new IllegalArgumentException(id);
            };
            // The sample has no relative media. The prepared model owns all HTML after read().
            var directory = Files.createTempDirectory("archiver-document-");
            HtmlDocumentForm.Model model;
            try {
                model = HtmlDocumentForm.Model.read(sample.write(directory));
            } finally {
                Files.deleteIfExists(directory.resolve(sample.name));
                Files.delete(directory);
            }
            return new PreviewSession<>() {
                final FormExample.Context<HtmlDocumentForm> context = new FormExample.Context<>(HtmlDocumentForm.class);
                final CompletableFuture<Void> loaded = new CompletableFuture<>();
                Subscription loading = Subscription.EMPTY;
                public HtmlDocumentForm.Model model() { return model; }
                public ApplicationContext context() { return context; }
                public CompletionStage<Void> ready() {
                    var viewer = context.form.getArticle();
                    loading = viewer.loadingProperty().subscribe(active -> {
                        if (!active) {
                            if (viewer.getError() == null) loaded.complete(null);
                            else loaded.completeExceptionally(viewer.getError());
                        }
                    });
                    return loaded;
                }
                public void close() { loading.unsubscribe(); loaded.cancel(false); }
            };
        }
    }

    public static final class Tag implements PreviewProvider<DocumentTag.Model, ApplicationContext> {
        public Class<DocumentTag.Model> modelType() { return DocumentTag.Model.class; }

        public PreviewSession<DocumentTag.Model, ApplicationContext> open(String id) {
            if (!id.equals("document-tag")) throw new IllegalArgumentException(id);
            var readonly = new CheckBox("Schreibgeschützt");
            readonly.setId("example-tag-readonly");
            var busy = new CheckBox("Beschäftigt");
            busy.setId("example-tag-busy");
            var assigned = new SimpleBooleanProperty(true);
            var status = new Label();
            status.setId("example-tag-status");
            status.textProperty().bind(assigned.map(present -> present ? "Beleg offen · zugewiesen" : "Beleg offen · entfernt"));
            var model = new DocumentTag.Model(Sample.INVOICE.tag, readonly.selectedProperty().not(),
                    busy.selectedProperty(), () -> assigned.set(false));
            return new FormExample<>(model, DocumentTag.class, form -> {
                var chipRow = new HBox();
                chipRow.getChildren().setAll(List.copyOf(form.getChildren()));
                chipRow.visibleProperty().bind(assigned);
                chipRow.managedProperty().bind(assigned);
                form.getChildren().setAll(new VBox(8, chipRow, new HBox(8, readonly, busy), status));
            }, status.textProperty()::unbind);
        }
    }

    public static final class Details implements PreviewProvider<DocumentDetailsForm.Model, ApplicationContext> {
        public Class<DocumentDetailsForm.Model> modelType() { return DocumentDetailsForm.Model.class; }
        public PreviewSession<DocumentDetailsForm.Model, ApplicationContext> open(String id) {
            var sample = switch (id) {
                case "details-invoice", "details-readonly", "details-busy" -> Sample.INVOICE;
                case "details-delivery" -> Sample.DELIVERY;
                default -> throw new IllegalArgumentException(id);
            };
            return new DetailsSession(sample, !id.equals("details-readonly"), id.equals("details-busy"));
        }
    }

    private static final class DetailsSession implements PreviewSession<DocumentDetailsForm.Model, ApplicationContext> {
        final FormExample.Context<DocumentDetailsForm> context = new FormExample.Context<>(DocumentDetailsForm.class);
        final DocumentDetailsForm.Model model;
        final boolean editable;

        DetailsSession(Sample sample, boolean editable, boolean busy) {
            this.editable = editable;
            model = new DocumentDetailsForm.Model(sample.entry(), new SimpleBooleanProperty(busy), this::edit);
        }
        public DocumentDetailsForm.Model model() { return model; }
        public ApplicationContext context() { return context; }
        public CompletionStage<Void> ready() {
            update(model.entry());
            return CompletableFuture.completedFuture(null);
        }
        private void edit(String tag, boolean add) {
            var state = context.form.getState();
            update(changeTag(state.entryProperty().get(), tag, add));
            if (add) state.tagProperty().set("");
        }
        private void update(Entry entry) {
            context.form.getState().update(entry, List.of(Sample.INVOICE.tag, Sample.DELIVERY.tag), editable);
        }
        public void close() {}
    }
}
