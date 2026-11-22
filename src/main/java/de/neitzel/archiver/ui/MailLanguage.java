package de.neitzel.archiver.ui;

import de.neitzel.fx.i18n.LanguageMenu;
import de.neitzel.fx.i18n.Localizer;
import java.util.Locale;
import de.neitzel.core.config.ApplicationDirectories;
import java.io.IOException;

final class MailLanguage {
    static final RecentDatabases SETTINGS = new RecentDatabases(
            ApplicationDirectories.configurationDirectory("Archiver").resolve("config.json"));
    static final Localizer LANGUAGES = new Localizer(initial(), Locale.GERMAN,
            new Localizer.Catalog(ArchiverApp.class, "Archiver", "de.neitzel.archiver"), LanguageMenu.CATALOG);

    private MailLanguage() {}

    private static Locale initial() {
        try {
            return SETTINGS.language();
        } catch (IOException failure) {
            System.getLogger(MailLanguage.class.getName()).log(System.Logger.Level.WARNING, "Cannot read language preference", failure);
            return null;
        }
    }

    static void remember(Locale value) {
        try {
            SETTINGS.rememberLanguage(value);
        } catch (IOException failure) {
            System.getLogger(MailLanguage.class.getName()).log(System.Logger.Level.WARNING, "Cannot save language preference", failure);
        }
    }
}
