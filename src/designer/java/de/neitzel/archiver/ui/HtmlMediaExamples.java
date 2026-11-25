package de.neitzel.archiver.ui;

import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.util.Subscription;

/** Provides the bound document and a different loopback image for each additional viewer. */
public final class HtmlMediaExamples implements PreviewProvider<HtmlDocumentForm.Model, ApplicationContext> {
    @Override public Class<HtmlDocumentForm.Model> modelType() { return HtmlDocumentForm.Model.class; }

    @Override public PreviewSession<HtmlDocumentForm.Model, ApplicationContext> open(String id) throws IOException {
        if (!id.equals("html-viewer-reference")) throw new IllegalArgumentException(id);
        return new Session();
    }

    private static final class Session implements PreviewSession<HtmlDocumentForm.Model, ApplicationContext> {
        private final FormExample.Context<HtmlDocumentForm> context = new FormExample.Context<>(HtmlDocumentForm.class);
        private final MediaExampleServer receipt;
        private final MediaExampleServer delivery;
        private final HtmlDocumentForm.Model model;
        private final Label requests = new Label();
        private final CompletableFuture<Void> loaded = new CompletableFuture<>();
        private List<HtmlViewer> additional = List.of();
        private Subscription loading = Subscription.EMPTY;
        private int receipts, deliveries;

        Session() throws IOException {
            receipt = MediaExampleServer.receipt(count -> { receipts = count; updateRequests(); });
            MediaExampleServer second = null;
            try {
                second = new MediaExampleServer(count -> { deliveries = count; updateRequests(); });
                delivery = second;
                var file = Files.createTempFile("archiver-media-preview-", ".html");
                try {
                    Files.writeString(file, page("Rechnung RE-042", receipt.image()));
                    model = HtmlDocumentForm.Model.read(file);
                } finally {
                    Files.delete(file);
                }
            } catch (IOException | RuntimeException failure) {
                if (second != null) second.close();
                receipt.close();
                throw failure;
            }
        }

        private void updateRequests() {
            requests.setText("Bildabrufe · Rechnung " + receipts + " · Lieferschein " + deliveries);
        }

        private static String page(String heading, String url) {
            return "<h2>" + heading + "</h2><img alt='Belegbild' src='" + url + "'>";
        }

        private static java.util.stream.Stream<Node> descendants(Node node) {
            if (!(node instanceof Parent parent)) return java.util.stream.Stream.of(node);
            return java.util.stream.Stream.concat(java.util.stream.Stream.of(node),
                    parent.getChildrenUnmodifiable().stream().flatMap(Session::descendants));
        }

        @Override public HtmlDocumentForm.Model model() { return model; }
        @Override public ApplicationContext context() { return context; }

        @Override public CompletionStage<Void> ready() {
            var article = context.form.getArticle();
            var layout = (BorderPane) article.getScene().getRoot();
            requests.setId("example-media-requests");
            updateRequests();
            if (layout.getBottom() == null) layout.setBottom(requests);
            additional = descendants(layout).filter(HtmlViewer.class::isInstance)
                    .map(HtmlViewer.class::cast).filter(viewer -> viewer != article).toList();
            for (var viewer : additional) viewer.setHtml(page("Lieferschein LS-018", delivery.image()));
            var subscriptions = java.util.stream.Stream.concat(java.util.stream.Stream.of(article), additional.stream())
                    .map(viewer -> viewer.loadingProperty().subscribe((before, active) -> checkReady(article)))
                    .toArray(Subscription[]::new);
            loading = Subscription.combine(subscriptions);
            checkReady(article);
            return loaded;
        }

        private void checkReady(HtmlViewer article) {
            var viewers = java.util.stream.Stream.concat(java.util.stream.Stream.of(article), additional.stream()).toList();
            if (viewers.stream().anyMatch(HtmlViewer::isLoading)) return;
            viewers.stream().map(HtmlViewer::getError).filter(java.util.Objects::nonNull).findFirst()
                    .ifPresentOrElse(loaded::completeExceptionally, () -> loaded.complete(null));
        }

        @Override public void close() {
            loading.unsubscribe();
            loaded.cancel(false);
            additional.forEach(HtmlViewer::close);
            delivery.close();
            receipt.close();
        }
    }
}
