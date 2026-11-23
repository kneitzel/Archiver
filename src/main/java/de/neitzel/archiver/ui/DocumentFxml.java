package de.neitzel.archiver.ui;

import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fx.view.LoadedView;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;

/** Loads one document view and owns its model registrations. */
record DocumentFxml(LoadedView view, ViewModelContext models) implements AutoCloseable {
    private static final ApplicationContext CONTROLLERS = controllers();

    static DocumentFxml load(String name, Object model) {
        var models = new ViewModelContext();
        try {
            return new DocumentFxml(
                    ViewLoader.load(DocumentFxml.class.getResource(name), model, CONTROLLERS, models), models);
        } catch (RuntimeException | Error failure) {
            try {
                models.close();
            } catch (RuntimeException | Error cleanupFailure) {
                if (failure != cleanupFailure) failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    private static ApplicationContext controllers() {
        var context = new ApplicationContext(DocumentFxml.class);
        context.addSingleton(Localizer.class, MailLanguage.LANGUAGES);
        return context;
    }

    @Override
    public void close() {
        // Closing the model context also closes its loaded view.
        models.close();
    }
}
