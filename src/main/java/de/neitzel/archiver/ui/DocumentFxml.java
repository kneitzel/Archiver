package de.neitzel.archiver.ui;

import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.view.LoadedView;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;

/**
 * Loads one document view and owns its model registrations.
 *
 * @param view JavaFX content being installed or managed
 * @param models view-model context used to resolve dependencies
 */
record DocumentFxml(LoadedView view, ViewModelContext models) implements AutoCloseable {
    /** Controllers used by document FXML. */
    private static final ApplicationContext CONTROLLERS = controllers();

    /**
     * Loads document FXML using the supplied view model context.
     *
     * @param name name used to register, select or present the item
     * @param model model presented by the current view
     * @return document FXML using the supplied view model context
     */
    static DocumentFxml load(String name, Object model) {
        var models = new ViewModelContext();
        try {
            return new DocumentFxml(
                    ViewLoader.loadWithDependencies(DocumentFxml.class.getResource(name), model, ArchiveViews.dependencies(CONTROLLERS), models), models);
        } catch (RuntimeException | Error failure) {
            try {
                models.close();
            } catch (RuntimeException | Error cleanupFailure) {
                if (failure != cleanupFailure) failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    /**
     * Registers the controllers needed to construct the FXML view.
     *
     * @return application context used to resolve the view and its dependencies
     */
    private static ApplicationContext controllers() {
        var context = new ApplicationContext(DocumentFxml.class);
        context.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
        return context;
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        // Closing the model context also closes its loaded view.
        models.close();
    }
}
