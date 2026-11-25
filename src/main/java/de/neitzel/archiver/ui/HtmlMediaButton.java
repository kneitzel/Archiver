package de.neitzel.archiver.ui;

import de.neitzel.fx.control.HtmlViewer;
import javafx.beans.binding.Bindings;
import javafx.scene.control.Button;
import lombok.Getter;

/** The external-media action belongs to the viewer of this document tab. */
public final class HtmlMediaButton extends Button {
    @Getter private HtmlViewer viewer;

    public HtmlMediaButton() {
        ArchiveIcons.MEDIA.install(this, "");
        setDisable(true);
        setOnAction(event -> { if (viewer != null) viewer.loadExternalImages(); });
    }

    public void setViewer(HtmlViewer viewer) {
        accessibleTextProperty().unbind();
        disableProperty().unbind();
        getTooltip().textProperty().unbind();
        this.viewer = viewer;
        if (viewer == null) {
            setDisable(true);
            setAccessibleText("");
            getTooltip().setText("");
            return;
        }
        accessibleTextProperty().bind(Bindings.when(viewer.externalImagesAllowedProperty())
                .then(viewer.mediaReloadTextProperty()).otherwise(viewer.mediaLoadTextProperty()));
        disableProperty().bind(viewer.loadingProperty().or(viewer.externalImagesAvailableProperty().not()));
        getTooltip().textProperty().bind(Bindings.when(viewer.externalImagesAvailableProperty())
                .then(Bindings.concat(accessibleTextProperty(), " · ", viewer.mediaTooltipTextProperty()))
                .otherwise(viewer.noExternalMediaTextProperty()));
    }
}
