package de.neitzel.archiver.ui;

import de.neitzel.fx.i18n.LanguageMenu;
import de.neitzel.fx.i18n.Localizer;
import java.util.Locale;
import java.io.IOException;

/** Loads and persists the language used by the mail archive interface. */
final class MailLanguage {
    /** Settings used by mail language. */
    static final UserSettings SETTINGS = UserSettings.DEFAULT;
    /** Languages used by mail language. */
    static final Localizer LANGUAGES = new Localizer(null, Locale.GERMAN,
            new Localizer.Catalog(ArchiverApp.class, "Archiver", "de.neitzel.archiver"), LanguageMenu.CATALOG);

    /** Restricts construction to the static operations on this type. */
    private MailLanguage() {}

    /** Reads the language preference without blocking controller initialization. */
    static void restore() {
        var initial = LANGUAGES.getLocale();
        Thread.ofVirtual().name("archiver-language").start(() -> {
            try {
                var saved = SETTINGS.language();
                if (saved != null) javafx.application.Platform.runLater(() -> {
                    if (LANGUAGES.getLocale().equals(initial)) LANGUAGES.setLocale(saved);
                });
            } catch (IOException failure) {
                System.getLogger(MailLanguage.class.getName()).log(System.Logger.Level.WARNING, "Cannot read language preference", failure);
            }
        });
    }

    /**
     * Persists a change of the mail interface language.
     *
     * @param value language to persist for subsequent sessions
     */
    static void remember(Locale value) {
        try {
            SETTINGS.rememberLanguage(value);
        } catch (IOException failure) {
            System.getLogger(MailLanguage.class.getName()).log(System.Logger.Level.WARNING, "Cannot save language preference", failure);
        }
    }
}
