package de.neitzel.archiver.ui;

import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/** Connects example data to the controller created for the current FXML draft. */
record FormExample<M, C>(M model, Context<C> context, Consumer<C> initialize,
                         Runnable cleanup) implements PreviewSession<M, ApplicationContext> {
    FormExample(M model, Class<C> controller, Consumer<C> initialize, Runnable cleanup) {
        this(model, new Context<>(controller), initialize, cleanup);
    }

    public CompletionStage<Void> ready() {
        initialize.accept(context.form);
        return CompletableFuture.completedFuture(null);
    }

    public void close() { cleanup.run(); }

    static final class Context<T> extends ApplicationContext {
        final Class<T> type;
        T form;
        Context(Class<T> type) { super(type); this.type = type; }
        @Override public <C> C createComponent(Class<? extends C> component) {
            C instance = super.createComponent(component);
            if (type.isInstance(instance)) form = type.cast(instance);
            return instance;
        }
    }
}
