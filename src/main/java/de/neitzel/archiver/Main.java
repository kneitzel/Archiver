package de.neitzel.archiver;

import de.neitzel.archiver.ui.ArchiveBrowser;
import java.util.Properties;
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
        configureGraphics(System.getProperties());
        Application.launch(ArchiveBrowser.class, args);
    }

    /**
     * Allows Metal to draw wide Retina windows and border masks above Prism's default
     * 4096-pixel limit. Prism still applies the device limit when it initializes.
     *
     * @param properties JVM properties read before the JavaFX toolkit starts
     */
    static void configureGraphics(Properties properties) {
        if (properties.getProperty("os.name", "").startsWith("Mac")) {
            properties.putIfAbsent("prism.maxTextureSize", "8192");
        }
    }
}
