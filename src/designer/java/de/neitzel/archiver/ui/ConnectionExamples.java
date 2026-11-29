package de.neitzel.archiver.ui;

import de.neitzel.fx.view.ViewDependencies;
import de.neitzel.archiver.archive.ArchiveDatabase.Profile;
import de.neitzel.fx.i18n.Localizer;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.util.List;
import java.util.Locale;

/** Localized forms backed by a fresh draft. Opening the sample needs no mail connection. */
public final class ConnectionExamples implements PreviewProvider<ConnectionForm.Draft, ViewDependencies> {
    /**
     * Identifies the model type supplied to the designer for this example.
     *
     * @return model class supported by this example provider
     */
    public Class<ConnectionForm.Draft> modelType() {
        return ConnectionForm.Draft.class;
    }

    /**
     * Creates the disposable session for the requested designer example.
     *
     * @param id identifier of the requested designer example
     * @return the disposable session for the requested designer example
     */
    public PreviewSession<ConnectionForm.Draft, ViewDependencies> open(String id) {
        var profile = switch (id) {
            case "connection-imap" -> new Profile("IMAP", "imap.example.org", "anna@example.org",
                    "", 993, "TLS", List.of("INBOX", "Rechnungen"), 30);
            case "connection-jmap" -> new Profile("JMAP", "https://mail.example.org/.well-known/jmap",
                    "ben@example.org", "team-archiv", 0, "Bearer", List.of("Team"), 7);
            default -> throw new IllegalArgumentException("Unknown connection example " + id);
        };
        var services = new ApplicationContext(ConnectionForm.class);
        services.addSingleton(Localizer.class, new Localizer(Locale.GERMAN, Locale.GERMAN,
                new Localizer.Catalog(ArchiverApp.class, "Archiver", "de.neitzel.archiver")));
        return new Session(new ConnectionForm.Draft(profile), ArchiveViews.dependencies(services));
    }

    /**
     * Owns the model and lifecycle of one connection preview session.
     *
     * @param model editable import or connection draft
     * @param context application context used to resolve the view and its dependencies
     */
    private record Session(ConnectionForm.Draft model, ViewDependencies context)
            implements PreviewSession<ConnectionForm.Draft, ViewDependencies> {
        /** Ends the example session and releases its owned resources. */
        public void close() {}
    }
}
