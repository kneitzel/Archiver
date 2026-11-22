package de.neitzel.archiver;

import de.neitzel.archiver.ui.ArchiveBrowser;
import javafx.application.Application;

/** Classpath entry point for the native app launcher. */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        Application.launch(ArchiveBrowser.class, args);
    }
}
