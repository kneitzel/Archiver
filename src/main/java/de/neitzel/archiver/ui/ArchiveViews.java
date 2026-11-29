package de.neitzel.archiver.ui;

import de.neitzel.fx.injection.NeitzelViewDependencies;
import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.injection.ApplicationContext;
import java.util.Set;

/** Supplies the managed FXML dependencies for the archive and its previews. */
public final class ArchiveViews {
    /** FXML declares document tags as repeated components. */
    private static final Set<Class<?>> COMPONENTS = Set.of(DocumentTag.class);

    /** Static FXML dependency factory. */
    private ArchiveViews() {}

    /**
     * Combines the view's controller and service context with the registered archive components.
     *
     * @param services context providing controllers and view services
     * @return dependencies for loading an archive view or component
     */
    public static ViewDependencies dependencies(ApplicationContext services) {
        return new NeitzelViewDependencies(services, COMPONENTS);
    }
}
