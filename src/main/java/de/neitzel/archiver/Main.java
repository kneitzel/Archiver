package de.neitzel.archiver;

import de.neitzel.archiver.ui.ArchiveBrowser;
import javafx.application.Application;

/** Classpath entry point for the native app launcher. */
public final class Main {
    /** Restricts construction to the static operations on this type. */
    private Main() {}

    /**
     * Launches the JavaFX application with the archive arguments supplied by the operating system.
     *
     * @param args arguments supplied at application launch
     */
    public static void main(String[] args) {
        Application.launch(ArchiveBrowser.class, args);
    }
}
