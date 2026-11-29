package de.neitzel.archiver.preview;

import de.neitzel.archiver.ui.ArchiveViews;
import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import javafx.beans.property.*;
import javafx.collections.FXCollections;

/** Two local saved documents and their tag catalogues, owned by one designer session. */
public final class SavedDocuments implements PreviewProvider<SavedDocuments.Model, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<Model> modelType() { return Model.class; }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return the disposable session for the requested designer example
     */
    public PreviewSession<Model, ViewDependencies> open(String id) {
        var model = new Model();
        model.show(switch (id) {
            case "saved-invoice" -> false;
            case "saved-delivery" -> true;
            default -> throw new IllegalArgumentException("Unknown saved document " + id);
        });
        return new Session(model, ArchiveViews.dependencies(new ApplicationContext(SavedDocumentForm.class)));
    }

    /**
     * Owns the model and lifecycle of one saved documents session.
     *
     * @param model bound input model for this view
     * @param context application context used to resolve the view and its dependencies
     */
    private record Session(Model model, ViewDependencies context) implements PreviewSession<Model, ViewDependencies> {
        /**
         * Signals that the example view can be inspected by the designer.
         *
         * @return completion signal for the requested view lifecycle transition
         */
        public CompletionStage<Void> ready() { return model.firstLoad; }
        /** Ends the example session and releases its owned resources. */
        public void close() { model.firstLoad.cancel(false); }
    }

    /** Holds the observable example state shown in the saved documents. */
    public static final class Model {
        /** Observable HTML used by saved documents. */
        final StringProperty html = new SimpleStringProperty();
        /** Observable tags used by saved documents. */
        final ListProperty<String> tags = new SimpleListProperty<>();
        /** Completion signal for first load in saved documents. */
        final CompletableFuture<Void> firstLoad = new CompletableFuture<>();
        /** Loopback server supplying the sample delivery-note image. */
        private boolean delivery;

        /** Switches between the invoice and delivery-note samples. */
        void next() { show(!delivery); }
        /**
         * Displays the selected sample together with its current tags.
         *
         * @param delivery whether to display the delivery-note sample
         */
        private void show(boolean delivery) {
            this.delivery = delivery;
            tags.set(delivery ? FXCollections.observableArrayList("Lieferung", "Lieferschein")
                    : FXCollections.observableArrayList("Rechnung", "Reise"));
            String body = delivery
                    ? "<h1>Lieferschein LS-018</h1><p>Wareneingang · 3 Archivkartons</p>"
                    : "<h1>Rechnung RE-042</h1><p>Büromaterial · 48,00 €</p>";
            String accent = delivery ? "#38643e" : "#294973";
            html.set("<!doctype html><html lang='de'><meta charset='UTF-8'><style>"
                    + "body{font:18px sans-serif;margin:24px;color:#23282b} h1{border-left:8px solid "
                    + accent + ";padding:12px;color:" + accent + "}</style><body>" + body + "</body></html>");
        }
    }
}
