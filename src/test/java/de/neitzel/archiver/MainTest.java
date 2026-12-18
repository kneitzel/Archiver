package de.neitzel.archiver;

import java.util.Properties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the graphics defaults applied before JavaFX initializes Prism. */
class MainTest {
    /** Creates the launcher fixture without starting JavaFX. */
    MainTest() {}

    /** The Metal renderer must accept both a 5K window and its wide border masks. */
    @Test void allowsWideRetinaWindows() {
        var properties = new Properties();
        properties.setProperty("os.name", "Mac OS X");
        Main.configureGraphics(properties);
        assertTrue(Integer.parseInt(properties.getProperty("prism.maxTextureSize")) >= 5120);
    }

    /** Keeps user overrides and platform defaults outside macOS. */
    @Test void preservesExplicitAndOtherPlatformSettings() {
        var properties = new Properties();
        properties.setProperty("os.name", "Linux");
        Main.configureGraphics(properties);
        assertNull(properties.getProperty("prism.maxTextureSize"));
        properties.setProperty("os.name", "Mac OS X");
        properties.setProperty("prism.maxTextureSize", "16384");
        Main.configureGraphics(properties);
        assertEquals("16384", properties.getProperty("prism.maxTextureSize"));
    }
}
