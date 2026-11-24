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
    @FXML private HtmlViewer article;
    private SavedDocuments.Model model;
    private Subscription listeners = Subscription.EMPTY;

    public static final class State extends ViewModel {
        private final SavedDocuments.Model document;
        public State(SavedDocuments.Model document) {
            super(document);
            this.document = document;
        }
        public ListProperty<String> tagsProperty() { return document.tags; }
        public StringProperty htmlProperty() { return document.html; }
    }

    @Override
    public void setViewModel(ViewModel viewModel) {
        model = ((State) viewModel).document;
        listeners = article.loadingProperty().subscribe((was, loading) -> {
            if (!loading && !model.firstLoad.isDone()) Platform.runLater(this::checkFirstLoad);
        });
        // The loader installs DirectBindings after handing the controller its ViewModel.
        Platform.runLater(this::checkFirstLoad);
    }

    private void checkFirstLoad() {
        if (model == null || model.firstLoad.isDone() || article.isLoading()) return;
        if (article.getError() != null) model.firstLoad.completeExceptionally(article.getError());
        else model.firstLoad.complete(null);
    }

    @FXML private void nextDocument() { model.next(); }

    @Override public void close() {
        listeners.unsubscribe();
        model = null;
        if (article != null) article.close();
    }
}
