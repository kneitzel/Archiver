package de.neitzel.archiver.ui;

import javafx.scene.control.Button;
import lombok.Getter;

/** A static reader action whose symbol and accessible description are authored in FXML. */
public final class ArchiveIconButton extends Button {
    @Getter private ArchiveIcons symbol;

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
