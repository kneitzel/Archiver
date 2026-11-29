package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;

/** The FXML bindings and row context live for one invocation of a popup. */
final class RowMenu implements AutoCloseable {
    /** View-model context released when the transient row menu closes. */
    private final ViewModelContext lifetime = new ViewModelContext();
    /** Context menu currently displaying the actions. */
    final ContextMenu popup;

    /**
     * Initializes the row menu with the supplied resource.
     *
     * @param resource resource path or key to resolve
     * @param target destination of the requested operation
     * @param controllers controller registry used to load the view
     */
    RowMenu(String resource, Object target, ApplicationContext controllers) {
        try {
            var view = ViewLoader.loadWithDependencies(RowMenu.class.getResource(resource), target, ArchiveViews.dependencies(controllers), lifetime);
            popup = java.util.Objects.requireNonNull(((Control) view.getRoot()).getContextMenu(), resource);
        } catch (RuntimeException | Error failure) {
            lifetime.close();
            throw failure;
        }
    }

    /** {@inheritDoc} */
    @Override public void close() {
        popup.setOnHidden(null);
        lifetime.close();
        popup.hide();
    }
}
