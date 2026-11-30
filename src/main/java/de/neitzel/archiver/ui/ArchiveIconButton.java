package de.neitzel.archiver.ui;

import javafx.scene.control.Button;
import lombok.Getter;

/** A static reader action whose symbol and accessible description are authored in FXML. */
public final class ArchiveIconButton extends Button {

    /** Creates an instance of {@code ArchiveIconButton}. */
    public ArchiveIconButton() {}

    /** Archive action icon installed on the button. */
    @Getter private ArchiveIcons symbol;

    /**
     * Updates the icon displayed by the archive button.
     *
     * @param symbol archive action icon to install
     */
    public void setSymbol(ArchiveIcons symbol) {
        this.symbol = symbol;
        if (symbol != null) {
            symbol.install(this, getAccessibleText());
            getTooltip().textProperty().bind(accessibleTextProperty());
        } else {
            setGraphic(null);
            setTooltip(null);
        }
    }
}
