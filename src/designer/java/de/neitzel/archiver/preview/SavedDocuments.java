package de.neitzel.archiver.preview;

import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import javafx.beans.property.*;
import javafx.collections.FXCollections;

/** Two local saved documents and their tag catalogues, owned by one designer session. */
public final class SavedDocuments implements PreviewProvider<SavedDocuments.Model, ApplicationContext> {
    public Class<Model> modelType() { return Model.class; }

    public PreviewSession<Model, ApplicationContext> open(String id) {
        var model = new Model();
        model.show(switch (id) {
            case "saved-invoice" -> false;
            case "saved-delivery" -> true;
            default -> throw new IllegalArgumentException("Unknown saved document " + id);
        });
        return new Session(model, new ApplicationContext(SavedDocumentForm.class));
    }

    private record Session(Model model, ApplicationContext context) implements PreviewSession<Model, ApplicationContext> {
        public CompletionStage<Void> ready() { return model.firstLoad; }
        public void close() { model.firstLoad.cancel(false); }
    }

    public static final class Model {
        final StringProperty html = new SimpleStringProperty();
        final ListProperty<String> tags = new SimpleListProperty<>();
        final CompletableFuture<Void> firstLoad = new CompletableFuture<>();
        private boolean delivery;

        void next() { show(!delivery); }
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
