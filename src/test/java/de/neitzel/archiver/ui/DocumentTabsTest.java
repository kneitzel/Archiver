package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.docking.*;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Scene;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises document tabs behavior using isolated fixtures. */
class DocumentTabsTest {

    /** Creates the DocumentTabsTest fixture. */
    DocumentTabsTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path root;

    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> Platform.setImplicitExit(false));
    }

    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param action action to invoke when the command is accepted
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null);
        Platform.runLater(task);
        task.get(10, TimeUnit.SECONDS);
    }

    /**
     * Verifies that independent document views can be opened and closed in docking tabs.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @Test void independentDocumentViewsCanBeOpenedAndClosedInDockingTabs() throws Exception {
        Files.writeString(root.resolve("Notiz.md"), "# Dokument im Tab");
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var prepared = DocumentViews.prepare(archive, entry, null);
            var closed = new AtomicInteger();
            var workspace = new AtomicReference<DockingManager>();
            var window = new AtomicReference<Stage>();
            var tabs = new ArrayList<Dockable>();
            fx(() -> {
                var pane = new DockPane();
                pane.getInitialLayout().setCenter(new DockGroupDefinition("messages"));
                var stage = new Stage();
                window.set(stage);
                stage.setScene(new Scene(pane, 650, 400));
                stage.show();
                var host = DockingManager.attach(stage, pane, new DockingOptions());
                workspace.set(host);
                for (int i = 0; i < 2; i++) {
                    var details = new DocumentDetails(archive, entry, new SimpleBooleanProperty(), (editor, tag, add) -> {});
                    details.update(entry, List.of(), true, new SimpleBooleanProperty());
                    var view = prepared.view(details);
                    var tab = new Dockable(new DockableId("document-" + i), view.content());
                    tab.setOnClosed(() -> { view.close().run(); closed.incrementAndGet(); });
                    tabs.add(tab);
                    assertInstanceOf(ActionResult.Applied.class, host.open(tab, DockTarget.area("messages")));
                }
                assertNotSame(tabs.get(0).getContent(), tabs.get(1).getContent());
                var tab = tabs.getFirst();
                host.activate(tab.getId());
                pane.applyCss();
                pane.layout();
                var input = (TextField) tab.getContent().lookup("#tag-input");
                assertNotNull(input);
                input.setText("Entwurf");
                assertInstanceOf(ActionResult.Applied.class, host.move(tab.getId(), DockTarget.floating()));
                assertNotSame(stage, input.getScene().getWindow());
                assertEquals("Entwurf", input.getText());
                assertInstanceOf(ActionResult.Applied.class, host.move(tab.getId(), DockTarget.returnToMain()));
                assertSame(stage, input.getScene().getWindow());
                assertEquals("Entwurf", input.getText());
                host.activate(tabs.getLast().getId());
                assertNotEquals("Entwurf", ((TextField) tabs.getLast().getContent().lookup("#tag-input")).getText());
                host.requestTabClose(tab.getId());
            });
            try {
                for (int i = 0; i < 4; i++) fx(() -> {});
                fx(() -> {
                    assertEquals(1, closed.get());
                    assertTrue(workspace.get().findDockable(tabs.getFirst().getId()).isEmpty());
                    assertTrue(workspace.get().findDockable(tabs.getLast().getId()).isPresent());
                    workspace.get().requestTabClose(tabs.getLast().getId());
                });
                for (int i = 0; i < 4; i++) fx(() -> {});
                assertEquals(2, closed.get());
            } finally { fx(() -> window.get().close()); }
        }
    }
}
