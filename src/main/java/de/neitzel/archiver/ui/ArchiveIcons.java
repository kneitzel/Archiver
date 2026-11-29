package de.neitzel.archiver.ui;

import de.neitzel.fx.control.ActionIcon;
import javafx.scene.control.Button;

/** Shared archive action symbols with button graphics and accessible descriptions. */
public enum ArchiveIcons {
    /** Previous option in the archive icons selection. */
    PREVIOUS("M10.5 2.5 L5 8 L10.5 13.5"),
    /** Next option in the archive icons selection. */
    NEXT("M5.5 2.5 L11 8 L5.5 13.5"),
    /** Save option in the archive icons selection. */
    SAVE("M2 2 H11 L14 5 V14 H2 Z M5 2 V6 H10 V2 M5 14 V9 H11 V14"),
    /** Clear option in the archive icons selection. */
    CLEAR("M2 4 H10 V2 M2 4 L5 7 M2 4 L5 1 M9 4 A5 5 0 1 1 4 11"),
    /** View option in the archive icons selection. */
    VIEW("M1 8 Q8 -1 15 8 Q8 17 1 8 Z M10 8 A2 2 0 1 1 6 8 A2 2 0 1 1 10 8"),
    /** External option in the archive icons selection. */
    EXTERNAL("M9 2 H14 V7 M14 2 L7 9 M6 3 H2 V14 H13 V10"),
    /** Location option in the archive icons selection. */
    LOCATION("M8 1 V4 M8 12 V15 M1 8 H4 M12 8 H15 M12 8 A4 4 0 1 1 4 8 A4 4 0 1 1 12 8 M8 8 H8.1"),
    /** Add option in the archive icons selection. */
    ADD("M8 3 V13 M3 8 H13"),
    /** Smaller text option in the archive icons selection. */
    SMALLER_TEXT("M1 13 L5 3 L9 13 M2.5 9 H7.5 M10.5 8 H15.5"),
    /** Larger text option in the archive icons selection. */
    LARGER_TEXT("M1 13 L5 3 L9 13 M2.5 9 H7.5 M10.5 8 H15.5 M13 5.5 V10.5"),
    /** Play option in the archive icons selection. */
    PLAY("M5 2.5 L13 8 L5 13.5 Z"),
    /** Pause option in the archive icons selection. */
    PAUSE("M5 3 V13 M11 3 V13"),
    /** Media option in the archive icons selection. */
    MEDIA("M2 3 H14 V13 H2 Z M2 11 L6 7 L9 10 L11 8 L14 11 M10 6 H10.1"),
    /** Trash option in the archive icons selection. */
    TRASH("M2 4 H14 M6 4 V2 H10 V4 M4 4 L5 14 H11 L12 4 M7 7 V11 M9 7 V11"),
    /** Empty trash option in the archive icons selection. */
    EMPTY_TRASH("M1 6 H10 M3 6 L4 14 H8 L9 6 M4 2 L11 3 M12 8 L15 11 M15 8 L12 11"),
    /** Close option in the archive icons selection. */
    CLOSE("M3 3 L13 13 M13 3 L3 13"),
    /** Connection option in the archive icons selection. */
    CONNECTION("M6 10 L10 6 M7 5 L9 3 A3 3 0 0 1 13 7 L11 9 M5 7 L3 9 A3 3 0 0 0 7 13 L9 11");

    /** Location of the file or archive entry. */
    private final String path;

    /**
     * Initializes the archive icons with the supplied path.
     *
     * @param path location of the file or archive entry
     */
    ArchiveIcons(String path) {
        this.path = path;
    }

    /**
     * Creates a button displaying the selected archive action symbol.
     *
     * @param description human-readable folder or entry description
     * @return control on which to install the action
     */
    Button button(String description) {
        var button = new Button();
        install(button, description);
        return button;
    }

    /**
     * Installs the action graphic and its descriptive text on the control.
     *
     * @param button control on which to install the action
     * @param description human-readable folder or entry description
     */
    void install(Button button, String description) {
        ActionIcon.install(button, description, path);
    }
}
