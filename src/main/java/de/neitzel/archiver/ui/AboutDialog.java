package de.neitzel.archiver.ui;

import java.io.IOException;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;

/** Application details and local license notices for the current Archiver build. */
final class AboutDialog extends Dialog<Void> {
    /** Opens the chosen project in the system browser. */
    private final Consumer<String> browse;

    /**
     * Creates a resizable information dialog owned by the invoking window.
     *
     * @param owner main or detached archive window
     * @param browse action for explicit clicks on project links
     * @throws IOException if packaged build information or license notices cannot be read
     */
    AboutDialog(Window owner, Consumer<String> browse) throws IOException {
        this.browse = browse;
        var credits = ProjectCredits.load();
        initOwner(owner);
        initModality(Modality.WINDOW_MODAL);
        setTitle("Über Archiver");
        setResizable(true);

        var logo = new ImageView(AboutDialog.class.getResource("/icon.png").toExternalForm());
        logo.setFitWidth(72);
        logo.setPreserveRatio(true);
        var name = new Label("Archiver");
        name.getStyleClass().add("app-title");
        var version = new Label("Version " + credits.version() + "  ·  MIT-Lizenz");
        var site = link("github.com/kneitzel/Archiver", "https://github.com/kneitzel/Archiver");
        var header = new HBox(16, logo, new VBox(4, name, version, site));
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(4, 8, 12, 8));

        var license = new TextArea(ProjectCredits.resource("LICENSE"));
        license.setEditable(false);
        license.setWrapText(true);
        var tabs = new TabPane(new Tab("MIT-Lizenz von Archiver", license),
                new Tab("Verwendete Projekte", projects(credits, false)),
                new Tab("Entwicklung und Tests", projects(credits, true)));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        var pane = getDialogPane();
        pane.getStylesheets().add(AboutDialog.class.getResource("archiver.css").toExternalForm());
        pane.setContent(new VBox(6, header, tabs));
        pane.setPrefSize(700, 560);
        pane.getButtonTypes().add(new ButtonType("Schließen", ButtonBar.ButtonData.CANCEL_CLOSE));
    }

    /**
     * Lists each module with its version and license below a shared project link.
     *
     * @param credits metadata of this build
     * @param development whether to show development and test dependencies
     * @return scrollable list with links to the individual projects
     */
    private ScrollPane projects(ProjectCredits credits, boolean development) {
        var list = new VBox(8);
        list.setPadding(new Insets(14));
        credits.projects(development).forEach((name, entries) -> {
            if (!list.getChildren().isEmpty()) list.getChildren().add(new Separator());
            var title = link(name, entries.getFirst().project().url());
            title.getStyleClass().add("section-title");
            var group = new VBox(4, title);
            for (var entry : entries) {
                var row = new Label(entry.module() + " " + entry.version() + " " + entry.project().license());
                row.setWrapText(true);
                row.setPadding(new Insets(0, 0, 0, 12));
                group.getChildren().add(row);
            }
            list.getChildren().add(group);
        });
        var scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        return scroll;
    }

    /**
     * Creates a project link that contacts the site only on activation.
     *
     * @param title visible name
     * @param url external project page
     * @return hyperlink with its target in the tooltip
     */
    private Hyperlink link(String title, String url) {
        var link = new Hyperlink(title);
        link.setTooltip(new Tooltip(url));
        link.setOnAction(event -> browse.accept(url));
        return link;
    }
}
