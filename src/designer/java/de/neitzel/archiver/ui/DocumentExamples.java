package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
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
    /** Restricts construction to the static operations on this type. */
    private DocumentExamples() {}

    /** Fixed invoice and delivery-note content used by the document previews. */
    enum Sample {
        /** Invoice option in the sample selection. */
        INVOICE("Rechnung.html", "Rechnung RE-042", "Büromaterial · 48,00 €", "Beleg offen"),
        /** Delivery option in the sample selection. */
        DELIVERY("Lieferschein.html", "Lieferschein LS-018", "Wareneingang · 3 Archivkartons", "Beleg geprüft");

        /** Name used to register, select or present the item. */
        final String name;
        /** Heading rendered above the sample content. */
        final String heading;
        /** Message or sample document body for presentation. */
        final String body;
        /** Label to assign, find or remove. */
        final String tag;
        /**
         * Initializes the sample for document preview with the supplied name.
         *
         * @param name name used to register, select or present the item
         * @param heading heading rendered above the sample content
         * @param body content used to build the message, request or document
         * @param tag label to assign, find or remove
         */
        Sample(String name, String heading, String body, String tag) {
            this.name = name;
            this.heading = heading;
            this.body = body;
            this.tag = tag;
        }

        /**
         * Writes the example HTML document into the temporary preview directory.
         *
         * @param directory filesystem directory on which the operation acts
         * @return temporary path of the generated example HTML file
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        Path write(Path directory) throws IOException {
            return Files.writeString(directory.resolve(name),
                    "<!doctype html><meta charset='utf-8'><h1>" + heading + "</h1><p>" + body + "</p>");
        }

        /**
         * Creates the catalog entry representing the example HTML file.
         *
         * @return the catalog entry representing the example HTML file
         */
        Entry entry() {
            return new Entry(name, "", name, "html", Instant.parse("2026-11-24T09:00:00Z"),
                    true, name, List.of(tag), "", "", null, "Indiziert", "");
        }
    }

    /**
     * Applies an add or remove operation to the selected document's tags.
     *
     * @param entry archive entry to inspect or modify
     * @param tag label to assign, find or remove
     * @param add whether to add the tag instead of removing it
     * @return entry carrying its resolved identity and current metadata
     */
    static Entry changeTag(Entry entry, String tag, boolean add) {
        var tags = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        tags.addAll(entry.tags());
        if (add) tags.add(tag); else tags.remove(tag);
        return entry.withTags(List.copyOf(tags));
    }

    /** Provides an HTML-document model backed by disposable sample files. */
    public static final class Html implements PreviewProvider<HtmlDocumentForm.Model, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<HtmlDocumentForm.Model> modelType() { return HtmlDocumentForm.Model.class; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return model presented by the current view
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        public PreviewSession<HtmlDocumentForm.Model, ViewDependencies> open(String id) throws IOException {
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
                public ViewDependencies context() { return ArchiveViews.dependencies(context); }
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

    /** Provides a tag model with example editing and busy states. */
    public static final class Tag implements PreviewProvider<DocumentTag.Model, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<DocumentTag.Model> modelType() { return DocumentTag.Model.class; }

        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return the disposable session for the requested designer example
         */
        public PreviewSession<DocumentTag.Model, ViewDependencies> open(String id) {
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

    /** Provides the selected archive entry and callbacks for the document details preview. */
    public static final class Details implements PreviewProvider<DocumentDetailsForm.Model, ViewDependencies> {
        /**
         * Identifies the model type supplied to the designer for this example.
         *
         * @return model class supported by this example provider
         */
        public Class<DocumentDetailsForm.Model> modelType() { return DocumentDetailsForm.Model.class; }
        /**
         * Creates the disposable session for the requested designer example.
         *
         * @param id identifier of the requested designer example
         * @return the disposable session for the requested designer example
         */
        public PreviewSession<DocumentDetailsForm.Model, ViewDependencies> open(String id) {
            var sample = switch (id) {
                case "details-invoice", "details-readonly", "details-busy" -> Sample.INVOICE;
                case "details-delivery" -> Sample.DELIVERY;
                default -> throw new IllegalArgumentException(id);
            };
            return new DetailsSession(sample, !id.equals("details-readonly"), id.equals("details-busy"));
        }
    }

    /** Owns the example document metadata and the form that displays its tags. */
    private static final class DetailsSession implements PreviewSession<DocumentDetailsForm.Model, ViewDependencies> {
        /** Application context used to resolve the view and its dependencies. */
        final FormExample.Context<DocumentDetailsForm> context = new FormExample.Context<>(DocumentDetailsForm.class);
        /** Bound model providing data and callbacks for the current view. */
        final DocumentDetailsForm.Model model;
        /** Whether changes to the selected entry are allowed. */
        final boolean editable;

        /**
         * Initializes the details session for document preview with the supplied sample.
         *
         * @param sample fixture document or account selected for the example
         * @param editable whether changes to the selected entry are allowed
         * @param busy observable flag blocking conflicting actions while work is running
         */
        DetailsSession(Sample sample, boolean editable, boolean busy) {
            this.editable = editable;
            model = new DocumentDetailsForm.Model(sample.entry(), new SimpleBooleanProperty(busy), this::edit);
        }
        /**
         * Supplies the example model used by the preview.
         *
         * @return model presented by the current view
         */
        public DocumentDetailsForm.Model model() { return model; }
        /**
         * Supplies the dependency context used to load the example FXML.
         *
         * @return application context used to resolve the view and its dependencies
         */
        public ViewDependencies context() { return ArchiveViews.dependencies(context); }
        /**
         * Signals that the example view can be inspected by the designer.
         *
         * @return completion signal for the requested view lifecycle transition
         */
        public CompletionStage<Void> ready() {
            update(model.entry());
            return CompletableFuture.completedFuture(null);
        }
        /**
         * Applies the requested tag change to the example entry.
         *
         * @param tag label to assign, find or remove
         * @param add whether to add the tag instead of removing it
         */
        private void edit(String tag, boolean add) {
            var state = context.form.getState();
            update(changeTag(state.entryProperty().get(), tag, add));
            if (add) state.tagProperty().set("");
        }
        /**
         * Refreshes the example form and its tag suggestions.
         *
         * @param entry archive entry to inspect or modify
         */
        private void update(Entry entry) {
            context.form.getState().update(entry, List.of(Sample.INVOICE.tag, Sample.DELIVERY.tag), editable);
        }
        /** Ends the example session and releases its owned resources. */
        public void close() {}
    }
}
