package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;

/** The FXML bindings and row context live for one invocation of a popup. */
final class RowMenu implements AutoCloseable {
    private final ViewModelContext lifetime = new ViewModelContext();
    final ContextMenu popup;

    RowMenu(String resource, Object target, ApplicationContext controllers) {
        try {
            var view = ViewLoader.load(RowMenu.class.getResource(resource), target, controllers, lifetime);
            popup = java.util.Objects.requireNonNull(((Control) view.getRoot()).getContextMenu(), resource);
        } catch (RuntimeException | Error failure) {
            lifetime.close();
            throw failure;
        }
    }

    @Override public void close() {
        popup.setOnHidden(null);
        lifetime.close();
        popup.hide();
    }
}
