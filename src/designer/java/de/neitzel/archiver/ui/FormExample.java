package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/**
 * Connects example data to the controller created for the current FXML draft.
 *
 * @param <M> model type exposed to the designer
 * @param <C> type of the component context
 * @param model model presented by the current view
 * @param services application context used to resolve the view and its dependencies
 * @param initialize callback for setting up the preview or view
 * @param cleanup callback to release the resources owned by the session
 */
record FormExample<M, C>(M model, Context<C> services, Consumer<C> initialize,
                         Runnable cleanup) implements PreviewSession<M, ViewDependencies> {
    /**
     * Initializes the form example with the supplied model.
     *
     * @param model model presented by the current view
     * @param controller controller bound to the loaded FXML
     * @param initialize callback for setting up the preview or view
     * @param cleanup callback to release the resources owned by the session
     */
    FormExample(M model, Class<C> controller, Consumer<C> initialize, Runnable cleanup) {
        this(model, new Context<>(controller), initialize, cleanup);
    }

    /** {@inheritDoc} */
    @Override public ViewDependencies context() { return ArchiveViews.dependencies(services); }

    /**
     * Signals that the example view can be inspected by the designer.
     *
     * @return completion signal for the requested view lifecycle transition
     */
    public CompletionStage<Void> ready() {
        initialize.accept(services.form);
        return CompletableFuture.completedFuture(null);
    }

    /** Ends the example session and releases its owned resources. */
    public void close() { cleanup.run(); }

    /**
     * Resolves the FXML dependencies supplied by the form example.
     *
     * @param <T> type of the value produced by the operation
     */
    static final class Context<T> extends ApplicationContext {
        /** Format or category recorded for this item. */
        final Class<T> type;
        /** Bound FXML form receiving updates from the current model. */
        T form;
        /**
         * Initializes the context for form example with the supplied type.
         *
         * @param type type name or format discriminator
         */
        Context(Class<T> type) { super(type); this.type = type; }
        /** {@inheritDoc} */
        @Override public <C> C createComponent(Class<? extends C> component) {
            C instance = super.createComponent(component);
            if (type.isInstance(instance)) form = type.cast(instance);
            return instance;
        }
    }
}
