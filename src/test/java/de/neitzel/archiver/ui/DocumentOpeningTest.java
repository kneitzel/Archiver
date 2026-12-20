package de.neitzel.archiver.ui;

import com.sun.javafx.application.ParametersImpl;
import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fx.view.DataGrid;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.stage.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises document opening behavior using isolated fixtures. */
class DocumentOpeningTest {

    /** Creates the DocumentOpeningTest fixture. */
    DocumentOpeningTest() {}

    /** Temporary directory allocated by JUnit for this test invocation. */
    @TempDir Path temporary;
    /**
     * Starts the JavaFX test toolkit before exercising controls.
     *
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @BeforeAll static void toolkit() throws Exception {
        FolderContentsSelectionTest.toolkit(); fx(() -> Platform.setImplicitExit(false));
    }
    /**
     * Runs the fixture action on the JavaFX application thread.
     *
     * @param action action to invoke when the command is accepted
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void fx(Runnable action) throws Exception {
        var task = new FutureTask<Void>(action, null); Platform.runLater(task); task.get(10, TimeUnit.SECONDS);
    }
    /**
     * Waits for the observed fixture condition within the test timeout.
     *
     * @param condition predicate that must hold for the operation
     * @param description human-readable folder or entry description
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    private static void await(BooleanSupplier condition, String description) throws Exception {
        var matched = new AtomicBoolean();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            fx(() -> matched.set(condition.getAsBoolean()));
            if (matched.get()) return;
            Thread.sleep(10);
        }
        fail("Timed out waiting for " + description);
    }

    /**
     * Verifies that opening from folder or trash uses tabs and reuses them without opening another window.
     *
     * @param extension filename extension used for format and policy checks
     * @param trash trash inventory or control used by the view
     * @throws Exception if fixture setup, the exercised operation or cleanup fails
     */
    @ParameterizedTest @CsvSource({"pdf,false", "html,false", "pdf,true", "html,true", "JPG,false", "TXT,false", "rtf,false", "rtf,true", "txt,true", "eml,false", "md,false"})
    void openingFromFolderOrTrashUsesTabsAndReusesThemWithoutOpeningAnotherWindow(String extension, boolean trash) throws Exception {
        var root = Files.createDirectory(temporary.resolve("Archiv"));
        Path file = root.resolve("Dokument." + extension);
        if (extension.equals("pdf")) {
            try (var pdf = new PDDocument()) {
                var page = new PDPage(); pdf.addPage(page);
                try (var text = new PDPageContentStream(pdf, page)) {
                    text.beginText(); text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    text.newLineAtOffset(50, 700); text.showText("PDF im Dokument-Tab"); text.endText();
                }
                pdf.save(file.toFile());
            }
        } else if (extension.equals("JPG")) {
            var image = new java.awt.image.BufferedImage(24, 16, java.awt.image.BufferedImage.TYPE_INT_RGB);
            assertTrue(javax.imageio.ImageIO.write(image, "jpg", file.toFile()));
            assertTrue(javax.imageio.ImageIO.write(image, "jpg", root.resolve("Zweites.jpeg").toFile()));
            assertTrue(javax.imageio.ImageIO.write(image, "jpg", root.resolve("Versteckt.jpg").toFile()));
            Files.writeString(root.resolve(".config"), "{\"hiddenFiles\":\"Versteckt.*\"}");
        } else if (extension.equals("rtf")) Files.writeString(file, "{\\rtf1 Test \\b Brief\\b0\\par}");
        else if (extension.equalsIgnoreCase("txt"))
            Files.writeString(file, "Grüße <b>Preis</b> 5 €", java.nio.charset.Charset.forName("windows-1252"));
        else if (extension.equals("eml")) Files.writeString(file, "Subject: Test\r\n\r\nBrief");
        else Files.writeString(file, "<html><body><h1>HTML im Dokument-Tab</h1></body></html>");
        try (var archive = new LocalArchive(root, false)) {
            archive.refresh(); if (trash) archive.deletePaths(List.of(file.getFileName().toString()));
        }
        var appRef = new AtomicReference<ArchiveBrowser>(); var stageRef = new AtomicReference<Stage>();
        var windows = new HashSet<Window>(); var opener = new AtomicReference<Runnable>();
        var extra = new AtomicReference<Runnable>();
        var slideshow = new AtomicReference<Runnable>();
        fx(() -> {
            var app = new ArchiveBrowser();
            try {
                var settings = ArchiveBrowser.class.getDeclaredField("settings"); settings.setAccessible(true);
                settings.set(app, new UserSettings(temporary.resolve("settings.json")));
            } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            ParametersImpl.registerParameters(app, new ParametersImpl(new String[]{root.toString()}));
            var stage = new Stage(); appRef.set(app); stageRef.set(stage); app.start(stage);
        });
        try {
            await(() -> {
                var bar = (MenuBar) stageRef.get().getScene().lookup(".menu-bar");
                return bar.getMenus().stream().flatMap(menu -> menu.getItems().stream())
                        .anyMatch(item -> item.getText().equals("Neu einlesen") && !item.isDisable());
            }, "archive readiness");
            if (!trash) await(() -> {
                if (!(stageRef.get().getScene().lookup(".data-grid") instanceof DataGrid<?, ?> grid)) {
                    return false;
                }
                var state = grid.stateProperty().get();
                return state != null && state.result() != null && state.result().rows().stream()
                        .map(row -> (FolderContents.Row) row.model())
                        .anyMatch(row -> row.entry() != null && row.entry().name().equals(file.getFileName().toString()));
            }, "document row in the file grid");
            fx(() -> {
                windows.addAll(Window.getWindows());
                if (trash) {
                    ((Button) stageRef.get().getScene().lookup("#trash-button")).fire();
                    var pane = (TrashPane) stageRef.get().getScene().lookup("#archive-trash");
                    @SuppressWarnings("unchecked") var items = (TableView<LocalArchive.TrashItem>) pane.lookup("#trash-items");
                    var item = items.getItems().getFirst();
                    opener.set(() -> pane.itemContextMenu(item).getItems().getFirst().fire());
                } else {
                    @SuppressWarnings("unchecked") var grid = (DataGrid<String, FolderContents.Row>) stageRef.get().getScene().lookup(".data-grid");
                    var contents = FolderContentsSelectionTest.ownerOf(grid);
                    var row = grid.stateProperty().get().result().rows().stream().map(item -> item.model())
                            .filter(item -> item.entry() != null && item.entry().name().equals(file.getFileName().toString()))
                            .findFirst().orElseThrow();
                    assertFalse(contents.contextMenu(row).getItems().get(1).isDisable(),
                            "Supported files must offer opening in a new tab");
                    opener.set(() -> contents.contextMenu(row).getItems().getFirst().fire());
                    extra.set(() -> contents.contextMenu(row).getItems().get(1).fire());
                    if (extension.equals("JPG")) slideshow.set(() -> contents.contextMenu(row).getItems().stream()
                            .filter(item -> "Diashow starten".equals(item.getText())).findFirst().orElseThrow().fire());
                }
                opener.get().run();
            });
            await(() -> stageRef.get().getScene().lookup("#document-details") != null, "document tab");
            if (extension.equalsIgnoreCase("txt")) checkEncodingChoices(stageRef.get());
            else fx(() -> assertNull(stageRef.get().getScene().lookup("#text-encoding")));
            var first = new AtomicReference<Node>();
            fx(() -> {
                first.set(stageRef.get().getScene().lookup("#document-details"));
                assertTrue(Window.getWindows().stream().filter(Stage.class::isInstance).allMatch(windows::contains),
                        "PDF and HTML must not open another document window");
                if (extension.equals("pdf") || extension.equals("JPG"))
                    assertNotNull(stageRef.get().getScene().lookup("ImageView"));
                else if (extension.equals("eml")) {
                    var scene = stageRef.get().getScene();
                    ((Button) scene.lookup("#zoom-in")).fire();
                    assertTrue(scene.lookup("#text-preview").getStyle().contains("125"));
                    ((Button) scene.lookup("#zoom-reset")).fire();
                } else if (!extension.equals("html")) {
                    var scene = stageRef.get().getScene();
                    var pane = assertInstanceOf(javafx.scene.web.WebView.class, scene.lookup("WebView"));
                    assertFalse(pane.getEngine().isJavaScriptEnabled());
                    ((Button) scene.lookup("#zoom-in")).fire();
                    assertEquals(1.25, pane.getFontScale());
                    assertEquals(1.0, pane.getZoom());
                    ((Button) scene.lookup("#zoom-reset")).fire();
                    assertEquals(1.0, pane.getFontScale());
                    boolean mac = System.getProperty("os.name").startsWith("Mac");
                    pane.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "+", "+",
                            javafx.scene.input.KeyCode.EQUALS, true, !mac, false, mac));
                    assertEquals(1.25, pane.getFontScale());
                    var input = scene.lookup("#tag-input");
                    if (input != null) {
                        input.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "-", "-",
                                javafx.scene.input.KeyCode.MINUS, false, !mac, false, mac));
                        assertEquals(1.25, pane.getFontScale());
                    }
                    ((Button) scene.lookup("#zoom-reset")).fire();
                } else {
                    assertNotNull(stageRef.get().getScene().lookup("WebView"));
                    var viewer = assertInstanceOf(de.neitzel.fx.control.HtmlViewer.class,
                            stageRef.get().getScene().lookup("#html-document"));
                    ((Button) stageRef.get().getScene().lookup("#zoom-in")).fire();
                    assertEquals(1.25, viewer.getZoom());
                    assertFalse(viewer.isExternalImagesAllowed());
                    ((Button) stageRef.get().getScene().lookup("#zoom-reset")).fire();
                    assertFalse(viewer.isMediaButtonVisible(), "Archiver places its localized action in the document toolbar");
                    var media = (Button) stageRef.get().getScene().lookup("#external-media-load");
                    assertEquals("Externe Medien laden", media.getAccessibleText());
                    assertTrue(media.isDisabled(), "This fixture contains no external images");
                }
                opener.get().run();
                assertSame(first.get(), stageRef.get().getScene().lookup("#document-details"), "Normal open reuses the tab");
                if (!trash) extra.get().run();
            });
            if (!trash) await(() -> {
                var details = stageRef.get().getScene().lookup("#document-details");
                return details != null && details != first.get();
            }, "additional document tab");
            if (extension.equals("JPG")) {
                var details = new AtomicReference<DocumentDetails>();
                fx(() -> {
                    details.set((DocumentDetails) stageRef.get().getScene().lookup("#document-details"));
                    var pane = details.get().getParent();
                    assertEquals("Dokument.JPG", details.get().entry().name());
                    ((Button) pane.lookup("#zoom-in")).fire();
                    assertEquals("125 %", ((Button) pane.lookup("#zoom-reset")).getText());
                    assertEquals("1 / 2 · Dokument.JPG", ((Label) pane.lookup("#image-position")).getText());
                    var next = (Button) pane.lookup("#next-image");
                    assertFalse(next.isDisabled());
                    next.fire();
                });
                await(() -> pictureShows(stageRef.get(), details.get(), "2 / 2 · Zweites.jpeg"), "next picture in the same tab");
                fx(() -> assertEquals("100 %", ((Button) details.get().getParent().lookup("#zoom-reset")).getText()));
                fx(() -> details.get().getParent().fireEvent(
                        new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "",
                                javafx.scene.input.KeyCode.LEFT, false, false, false, false)));
                await(() -> pictureShows(stageRef.get(), details.get(), "1 / 2 · Dokument.JPG"), "previous picture by keyboard");
                fx(() -> assertEquals("125 %", ((Button) details.get().getParent().lookup("#zoom-reset")).getText()));
                fx(() -> assertTrue(stageRef.get().getScene().lookup(".tree-view").lookupAll(".tree-cell").stream()
                        .filter(TreeCell.class::isInstance).map(TreeCell.class::cast)
                        .anyMatch(cell -> cell.getContextMenu() != null && cell.getContextMenu().getItems().stream()
                                .anyMatch(item -> "Diashow starten".equals(item.getText())))));
                fx(slideshow.get());
                await(() -> slideLoaded(stageRef.get(), "1 / 2 · Dokument.JPG"), "first slide");
                fx(() -> {
                    slideshowButton(stageRef.get(), "Pause").fire();
                    slideshowButton(stageRef.get(), "Weiter").fire();
                });
                await(() -> slideLoaded(stageRef.get(), "2 / 2 · Zweites.jpeg"), "next slide");
            }
        } finally {
            fx(() -> {
                try {
                    var workspace = ArchiveBrowser.class.getDeclaredField("workspace"); workspace.setAccessible(true);
                    ((ArchiveWorkspace) workspace.get(appRef.get())).quit();
                } catch (ReflectiveOperationException failure) { throw new RuntimeException(failure); }
            });
            for (int i = 0; i < 4; i++) fx(() -> {});
            fx(() -> { appRef.get().stop(); stageRef.get().hide(); });
        }
    }

    /**
     * Checks the displayed picture caption against the expected result.
     *
     * @param stage JavaFX window containing the controls
     * @param details view presenting document metadata and tags
     * @param caption text describing the currently displayed item
     * @return true when the reader displays the requested picture
     */
    private static boolean pictureShows(Stage stage, DocumentDetails details, String caption) {
        var label = (Label) details.getParent().lookup("#image-position");
        return stage.getScene().lookup("#document-details") == details && label != null
                && caption.equals(label.getText()) && caption.endsWith(details.entry().name());
    }

    /**
     * Checks whether the requested slide finished loading into the stage.
     *
     * @param stage JavaFX window containing the controls
     * @param caption text describing the currently displayed item
     * @return true when the requested slide finished loading into the stage
     */
    private static boolean slideLoaded(Stage stage, String caption) {
        var pane = stage.getScene().lookup("#archive-slideshow");
        if (pane == null) return false;
        var image = (javafx.scene.image.ImageView) pane.lookup("ImageView");
        return image != null && image.getImage() != null && pane.lookupAll(".label").stream()
                .filter(Label.class::isInstance).map(Label.class::cast).anyMatch(label -> caption.equals(label.getText()));
    }

    /**
     * Locates a slideshow control inside the live stage.
     *
     * @param stage JavaFX window containing the controls
     * @param label human-readable label presented in the interface
     * @return a slideshow control inside the live stage
     */
    private static Button slideshowButton(Stage stage, String label) {
        return stage.getScene().lookup("#archive-slideshow").lookupAll(".button").stream()
                .filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> label.equals(button.getAccessibleText())).findFirst().orElseThrow();
    }

    /** Exercises manual overrides and automatic decoding without replacing the document tab.
     * @param stage active viewer window
     * @throws Exception if the WebView does not update
     */
    private static void checkEncodingChoices(Stage stage) throws Exception {
        var web = new AtomicReference<javafx.scene.web.WebView>();
        var selector = new AtomicReference<ComboBox<String>>();
        fx(() -> {
            var scene = stage.getScene();
            web.set((javafx.scene.web.WebView) scene.lookup("WebView"));
            @SuppressWarnings("unchecked") var choices = (ComboBox<String>) scene.lookup("#text-encoding");
            selector.set(choices);
            assertEquals("Auto (windows-1252)", choices.getValue());
            ((Button) scene.lookup("#zoom-in")).fire();
        });
        String expected = "Grüße <b>Preis</b> 5 €";
        await(() -> showsText(web.get(), expected), "automatic Windows-1252 preview");
        fx(() -> {
            selector.get().setValue("UTF-16LE");
            selector.get().setValue("UTF-8");
        });
        await(() -> showsText(web.get(), "Gr��e <b>Preis</b> 5 �"), "last manual choice");
        fx(() -> selector.get().setValue("ISO-8859-1"));
        await(() -> showsText(web.get(), "Grüße <b>Preis</b> 5 �"), "manual Latin-1");
        fx(() -> selector.get().getSelectionModel().selectFirst());
        await(() -> showsText(web.get(), expected), "automatic encoding restored");
        fx(() -> {
            assertSame(web.get(), stage.getScene().lookup("WebView"));
            assertEquals(1.25, web.get().getFontScale());
            ((Button) stage.getScene().lookup("#zoom-reset")).fire();
        });
    }

    /** Checks literal visible text after an asynchronous WebView reload.
     * @param web reader under test
     * @param expected literal characters
     * @return whether the document is ready and contains the expected text
     */
    private static boolean showsText(javafx.scene.web.WebView web, String expected) {
        var document = web.getEngine().getDocument();
        return document != null && document.getDocumentElement().getTextContent().contains(expected);
    }

    /**
     * Checks two actual HTML docking tabs against an uncached loopback image server.
     * @throws Exception on archive, display or HTTP fixture failure
     */
    @Test void externalMediaGrantEndsWithItsTab() throws Exception {
        var requests = new CopyOnWriteArrayList<String>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var image = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, 1), "png", image);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestURI().getPath());
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.getResponseHeaders().set("Cache-Control", "no-store, no-cache, max-age=0");
                exchange.sendResponseHeaders(200, image.size());
                image.writeTo(exchange.getResponseBody());
            }
        });
        server.start();
        try (var archive = new LocalArchive(temporary, false)) {
            for (String name : List.of("A", "B")) {
                Files.writeString(temporary.resolve(name + ".html"), "<html><body>" + name
                        + "<img src='http://127.0.0.1:" + server.getAddress().getPort() + "/" + name + ".png'></body></html>");
            }
            var entries = archive.refresh().entries();
            var host = new AtomicReference<de.neitzel.fx.docking.DockingManager>();
            var stage = new AtomicReference<Stage>();
            var tabs = new ArrayList<de.neitzel.fx.docking.Dockable>();
            fx(() -> {
                var pane = new de.neitzel.fx.docking.DockPane();
                pane.getInitialLayout().setCenter(new de.neitzel.fx.docking.DockGroupDefinition("documents"));
                var window = new Stage();
                stage.set(window);
                window.setScene(new javafx.scene.Scene(pane, 780, 500));
                window.show();
                host.set(de.neitzel.fx.docking.DockingManager.attach(window, pane, new de.neitzel.fx.docking.DockingOptions()));
            });
            try {
                for (String name : List.of("A", "B", "A")) {
                    var entry = entries.stream().filter(e -> e.name().equals(name + ".html")).findFirst().orElseThrow();
                    var prepared = DocumentViews.prepare(archive, entry, null);
                    fx(() -> {
                        var details = new DocumentDetails(archive, entry, new javafx.beans.property.SimpleBooleanProperty(),
                                (editor, tag, add) -> {});
                        var view = prepared.view(details);
                        var tab = new de.neitzel.fx.docking.Dockable(new de.neitzel.fx.docking.DockableId("tab" + tabs.size()),
                                view.content());
                        tab.setOnClosed(view.close());
                        tabs.add(tab);
                        host.get().open(tab, de.neitzel.fx.docking.DockTarget.area("documents"));
                    });
                    var tab = tabs.getLast();
                    await(() -> readyMedia(tab, false), "blocked tab " + name);
                    if (tabs.size() == 1) continue;
                    int prior = tabs.size() - 2;
                    assertEquals(Collections.nCopies(prior, "/A.png"), requests);
                    var a = prior == 0 ? tabs.getFirst() : tab;
                    fx(() -> {
                        host.get().activate(a.getId());
                        var button = (HtmlMediaButton) a.getContent().lookup("#external-media-load");
                        assertEquals("Externe Medien laden", button.getAccessibleText());
                        button.fire();
                    });
                    await(() -> readyMedia(a, true) && requests.size() > prior, "uncached A request");
                    var b = tabs.get(1);
                    fx(() -> host.get().activate(b.getId()));
                    await(() -> readyMedia(b, false), "B remains blocked");
                    assertEquals(Collections.nCopies(prior + 1, "/A.png"), requests);
                    fx(() -> host.get().requestTabClose(a.getId()));
                    await(() -> host.get().findDockable(a.getId()).isEmpty(), "A closed");
                }
            } finally {
                fx(() -> {
                    if (tabs.size() > 1) host.get().requestTabClose(tabs.get(1).getId());
                    stage.get().close();
                });
            }
        } finally {
            server.stop(0);
        }
    }

    /**
     * Waits for the actual WebKit load as well as the media policy.
     * @param tab document under observation
     * @param allowed expected tab-local policy
     * @return whether the full rendering cycle has finished
     */
    private static boolean readyMedia(de.neitzel.fx.docking.Dockable tab, boolean allowed) {
        var button = (HtmlMediaButton) tab.getContent().lookup("#external-media-load");
        var web = (javafx.scene.web.WebView) tab.getContent().lookup("WebView");
        return button != null && !button.isDisabled() && button.getViewer().isExternalImagesAllowed() == allowed
                && web != null && web.getEngine().getLoadWorker().getState() == javafx.concurrent.Worker.State.SUCCEEDED;
    }
}
