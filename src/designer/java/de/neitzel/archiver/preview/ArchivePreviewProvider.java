package de.neitzel.archiver.preview;

import de.neitzel.archiver.ui.ArchiveViews;
import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.ui.ArchiveWindowController;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;

/** Supplies disposable archive model fixtures to the JavaFX designer. */
public final class ArchivePreviewProvider implements PreviewProvider<ExampleWindow, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<ExampleWindow> modelType() { return ExampleWindow.class; }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return the disposable session for the requested designer example
     */
    public PreviewSession<ExampleWindow, ViewDependencies> open(String id) {
        if (!id.equals("archive-window")) throw new IllegalArgumentException("Unknown example " + id);
        return new Session(new ExampleWindow(), ArchiveViews.dependencies(new ApplicationContext(ArchiveWindowController.class)));
    }

    /**
     * Owns the model and lifecycle of one archive preview provider session.
     *
     * @param model model presented by the current view
     * @param context application context used to resolve the view and its dependencies
     */
    private record Session(ExampleWindow model, ViewDependencies context)
            implements PreviewSession<ExampleWindow, ViewDependencies> {
        /** Ends the example session and releases its owned resources. */
        public void close() { model.releaseWindowControls(); }
    }
}
