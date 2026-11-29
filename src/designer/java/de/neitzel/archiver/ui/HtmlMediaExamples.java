package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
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
public final class HtmlMediaExamples implements PreviewProvider<HtmlDocumentForm.Model, ViewDependencies> {
    /** {@inheritDoc} */
    @Override public Class<HtmlDocumentForm.Model> modelType() { return HtmlDocumentForm.Model.class; }

    /** {@inheritDoc} */
    @Override public PreviewSession<HtmlDocumentForm.Model, ViewDependencies> open(String id) throws IOException {
        if (!id.equals("html-viewer-reference")) throw new IllegalArgumentException(id);
        return new Session();
    }

    /** Owns the model and lifecycle of one HTML media preview session. */
    private static final class Session implements PreviewSession<HtmlDocumentForm.Model, ViewDependencies> {
        /** Application context used to resolve the view and its dependencies. */
        private final FormExample.Context<HtmlDocumentForm> context = new FormExample.Context<>(HtmlDocumentForm.class);
        /** Loopback server supplying the sample receipt image. */
        private final MediaExampleServer receipt;
        /** Loopback server supplying the sample delivery-note image. */
        private final MediaExampleServer delivery;
        /** Bound model providing data and callbacks for the current view. */
        private final HtmlDocumentForm.Model model;
        /** Status control showing resource requests made by the sample document. */
        private final Label requests = new Label();
        /** Completion signal for loaded in HTML media preview. */
        private final CompletableFuture<Void> loaded = new CompletableFuture<>();
        /** Collection of additional maintained by HTML media preview. */
        private List<HtmlViewer> additional = List.of();
        /** Active load or subscription controlling the current view. */
        private Subscription loading = Subscription.EMPTY;
        /** Number of image requests received for the receipt sample. */
        private int receipts;
        /** Number of image requests received for the delivery-note sample. */
        private int deliveries;

        /**
         * Initializes the session for HTML media preview.
         *
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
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

        /** Updates the preview labels with receipt and delivery-note image request counts. */
        private void updateRequests() {
            requests.setText("Bildabrufe · Rechnung " + receipts + " · Lieferschein " + deliveries);
        }

        /**
         * Builds an HTML sample referencing an image served by the local fixture.
         *
         * @param heading heading rendered above the sample content
         * @param url endpoint or resource address
         * @return an HTML sample referencing an image served by the local fixture
         */
        private static String page(String heading, String url) {
            return "<h2>" + heading + "</h2><img alt='Belegbild' src='" + url + "'>";
        }

        /**
         * Traverses a preview scene subtree to find nested controls.
         *
         * @param node root of the JavaFX or parsed document subtree
         * @return stream of scene nodes under the chosen preview root
         */
        private static java.util.stream.Stream<Node> descendants(Node node) {
            if (!(node instanceof Parent parent)) return java.util.stream.Stream.of(node);
            return java.util.stream.Stream.concat(java.util.stream.Stream.of(node),
                    parent.getChildrenUnmodifiable().stream().flatMap(Session::descendants));
        }

        /** {@inheritDoc} */
        @Override public HtmlDocumentForm.Model model() { return model; }
        /** {@inheritDoc} */
        @Override public ViewDependencies context() { return ArchiveViews.dependencies(context); }

        /** {@inheritDoc} */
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

        /**
         * Checks that the designer fixture completed its initial state transition.
         *
         * @param article example article used to populate the reader
         */
        private void checkReady(HtmlViewer article) {
            var viewers = java.util.stream.Stream.concat(java.util.stream.Stream.of(article), additional.stream()).toList();
            if (viewers.stream().anyMatch(HtmlViewer::isLoading)) return;
            viewers.stream().map(HtmlViewer::getError).filter(java.util.Objects::nonNull).findFirst()
                    .ifPresentOrElse(loaded::completeExceptionally, () -> loaded.complete(null));
        }

        /** {@inheritDoc} */
        @Override public void close() {
            loading.unsubscribe();
            loaded.cancel(false);
            additional.forEach(HtmlViewer::close);
            delivery.close();
            receipt.close();
        }
    }
}
