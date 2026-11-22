package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.docking.*;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Scene;
import javafx.scene.control.MenuBar;
import javafx.stage.Stage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class DocumentTabsTest {
    @TempDir Path root;

    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit();
        fx(() -> Platform.setImplicitExit(false));
    }

    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null);
        Platform.runLater(task);
        task.get(10, TimeUnit.SECONDS);
    }

    @Test void independentDocumentViewsCanBeOpenedAndClosedInDockingTabs() throws Exception {
        Files.writeString(root.resolve("Notiz.md"), "# Dokument im Tab");
        try (var archive = new LocalArchive(root, false)) {
            var entry = archive.refresh().entries().getFirst();
            var prepared = DocumentViews.prepare(archive, entry, null);
            var closed = new AtomicInteger();
            var workspace = new AtomicReference<ArchiveWorkspace>();
            var window = new AtomicReference<Stage>();
            var tabs = new ArrayList<Dockable>();
            fx(() -> {
                var layout = new DockLayout();
                layout.setCenter(new DockGroupDefinition("messages"));
                var host = new ArchiveWorkspace(layout);
                workspace.set(host);
                var stage = new Stage();
                window.set(stage);
                stage.setScene(new Scene(host.pane, 650, 400));
                stage.show();
                host.attach(stage, owner -> new MenuBar());
                for (int i = 0; i < 2; i++) {
                    var details = new DocumentDetails(archive, entry, new SimpleBooleanProperty(), (editor, tag, add) -> {});
                    details.update(entry, List.of(), true, new SimpleBooleanProperty());
                    var view = prepared.view(details);
                    var tab = new Dockable(new DockableId("document-" + i), view.content());
                    tab.setOnClosed(() -> { view.close().run(); closed.incrementAndGet(); });
                    tabs.add(tab);
                    host.show(tab, "messages");
                }
                assertNotSame(tabs.get(0).getContent(), tabs.get(1).getContent());
                assertTrue(host.activate("document-0"));
                assertTrue(host.activate("document-1"));
                host.close(tabs.getFirst());
            });
            try {
                for (int i = 0; i < 4; i++) fx(() -> {});
                fx(() -> {
                    assertEquals(1, closed.get());
                    assertFalse(workspace.get().activate("document-0"));
                    assertTrue(workspace.get().activate("document-1"));
                    workspace.get().close(tabs.getLast());
                });
                for (int i = 0; i < 4; i++) fx(() -> {});
                assertEquals(2, closed.get());
            } finally { fx(() -> window.get().close()); }
        }
    }
}
