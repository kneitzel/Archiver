package de.neitzel.archiver.preview;

import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import javafx.application.Platform;
import javafx.beans.property.StringProperty;
import javafx.beans.property.ListProperty;
import javafx.fxml.FXML;
import javafx.util.Subscription;

/** Switches sample documents and waits for the HTML loaded by the FXML binding. */
@Singleton
@ViewModelClass(SavedDocumentForm.State.class)
public final class SavedDocumentForm implements HasViewModel, AutoCloseable {
    /** FXML HTML viewer for article in the saved document form view. */
    @FXML private HtmlViewer article;
    /** Bound model providing data and callbacks for the current view. */
    private SavedDocuments.Model model;
    /** Subscriptions disconnected when the bound view is released. */
    private Subscription listeners = Subscription.EMPTY;

    /** Exposes the current sample document tags and HTML for designer bindings. */
    public static final class State extends ViewModel {
        /** Document being opened, indexed or edited. */
        private final SavedDocuments.Model document;
        /**
         * Initializes the state for saved document form with the supplied document.
         *
         * @param document document being opened, indexed or edited
         */
        public State(SavedDocuments.Model document) {
            super(document);
            this.document = document;
        }
        /**
         * Exposes observable tags for bindings in saved document form.
         *
         * @return the observable tags used by the view
         */
        public ListProperty<String> tagsProperty() { return document.tags; }
        /**
         * Exposes observable HTML for bindings in saved document form.
         *
         * @return the observable HTML used by the view
         */
        public StringProperty htmlProperty() { return document.html; }
    }

    /** {@inheritDoc} */
    @Override
    public void setViewModel(ViewModel viewModel) {
        model = ((State) viewModel).document;
        listeners = article.loadingProperty().subscribe((was, loading) -> {
            if (!loading && !model.firstLoad.isDone()) Platform.runLater(this::checkFirstLoad);
        });
        // The loader installs DirectBindings after handing the controller its ViewModel.
        Platform.runLater(this::checkFirstLoad);
    }

    /** Verifies the initial document was loaded into the preview. */
    private void checkFirstLoad() {
        if (model == null || model.firstLoad.isDone() || article.isLoading()) return;
        if (article.getError() != null) model.firstLoad.completeExceptionally(article.getError());
        else model.firstLoad.complete(null);
    }

    /** Replaces the current designer sample with the next saved document. */
    @FXML private void nextDocument() { model.next(); }

    /** {@inheritDoc} */
    @Override public void close() {
        listeners.unsubscribe();
        model = null;
        if (article != null) article.close();
    }
}
