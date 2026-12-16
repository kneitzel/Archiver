package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.EpubBook;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.Label;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.web.WebView;

/** Displays an EPUB chapter and tracks the reader position as the viewport changes. */
final class EpubPane extends BorderPane {
    /** Visible block used by EPUB pane. */
    private static final String VISIBLE_BLOCK = """
            (() => {
              const blocks = [...document.querySelectorAll('[data-archiver-paragraph]')];
              const visible = blocks.find(block => block.getBoundingClientRect().bottom > 4);
              return visible ? Number(visible.dataset.archiverParagraph) : -1;
            })()
            """;

    /** Control used to display or edit view in EPUB pane. */
    private final WebView view = new WebView();
    /** Opened EPUB package supplying chapter text and navigation. */
    private final EpubBook book;
    /** Captures reader anchors as the visible position changes. */
    private final ReadingTracker tracker;
    /** Bound reader navigation controls. */
    private final DocumentFxml toolbar;
    /** Observable unit used by EPUB pane. */
    private final SimpleIntegerProperty unit = new SimpleIntegerProperty();
    /** Observable closed used by EPUB pane. */
    private final SimpleBooleanProperty closed = new SimpleBooleanProperty();
    /** Position within the indexed unit of the document. */
    private int block;
    /** Current reader font size used to lay out chapter text. */
    private int fontSize = 18;
    /** Current size and reset action. */
    private final javafx.scene.control.Button reset = new javafx.scene.control.Button();
    /** Whether the page change was initiated by the user. */
    private boolean userNavigated;
    /** Active load or subscription controlling the current view. */
    private boolean loading;

    /**
     * Initializes the EPUB pane with the supplied book.
     *
     * @param book book metadata or opened publication
     * @param start initial offset or reader location
     * @param tracker recipient of changes to the reader's visible position
     * @param status label receiving reader status and persistence errors
     */
    EpubPane(EpubBook book, Anchor start, ReadingTracker tracker, Label status) {
        this(book, start, tracker, status, null);
    }

    /** Constructs a reader with its size restored before the initial anchor.
     * @param book source document
     * @param start starting position
     * @param tracker position changes
     * @param status reader notices
     * @param preference per-document choice, if available
     */
    EpubPane(EpubBook book, Anchor start, ReadingTracker tracker, Label status,
             de.neitzel.archiver.core.ViewScale preference) {
        this.book = book;
        if (preference != null) fontSize = preference.value();
        this.tracker = tracker;
        view.setContextMenuEnabled(false);
        view.getEngine().setCreatePopupHandler(options -> null);
        view.getEngine().getLoadWorker().stateProperty().addListener((value, before, after) -> {
            if (after == Worker.State.SUCCEEDED && !closed.get()) {
                loading = false;
                applyLayout();
                if (userNavigated) {
                    record();
                }
            } else if (after == Worker.State.FAILED && !closed.get()) {
                status.setText("EPUB-Kapitel konnte nicht angezeigt werden.");
            }
        });
        view.addEventFilter(ScrollEvent.SCROLL, event -> Platform.runLater(this::observeScroll));
        view.addEventFilter(MouseEvent.MOUSE_RELEASED, event -> Platform.runLater(this::observeScroll));
        view.addEventFilter(KeyEvent.KEY_RELEASED, event -> Platform.runLater(this::observeScroll));
        view.widthProperty().addListener((value, before, after) -> Platform.runLater(this::applyLayout));

        var navigation = ReaderToolbar.epub(unit, book.chapters().stream().map(chapter -> chapter.label()).toList(),
                closed.not(), target -> show(target, 0, true), delta -> {
                    resize(delta);
                    if (preference != null) preference.select(fontSize);
                });
        toolbar = DocumentFxml.load("EpubToolbar.fxml", navigation);
        ReaderToolbar.installReaderShortcuts(this, navigation.previous(), navigation.next());
        reset.setAccessibleText("Schriftgröße auf 18 px zurücksetzen");
        reset.setText(fontSize + " px");
        reset.setId("epub-reset");
        reset.setOnAction(event -> {
            resize(18 - fontSize);
            if (preference != null) preference.select(fontSize);
        });
        setTop(new javafx.scene.layout.HBox(5, toolbar.view().getRoot(), reset));
        setCenter(view);
        show(Math.clamp(start.unit(), 0, book.chapters().size() - 1), start.block(), false);
    }

    /**
     * Displays the selected chapter and updates the reader location.
     *
     * @param unit reader unit containing the saved location
     * @param requestedBlock saved passage index for restoring the initial chapter position
     * @param deliberate whether the change was explicitly requested
     */
    private void show(int unit, int requestedBlock, boolean deliberate) {
        if (closed.get()) return;
        this.unit.set(unit);
        int count = book.chapters().get(unit).paragraphs().size();
        block = count == 0 ? -1 : Math.clamp(requestedBlock, 0, count - 1);
        userNavigated = deliberate;
        loading = true;
        view.getEngine().loadContent(DocumentViews.html(book.chapters().get(unit).html()));
    }

    /**
     * Changes font size within the supported range and reapplies chapter layout.
     *
     * @param delta change relative to the current value
     */
    private void resize(int delta) {
        fontSize = Math.clamp(fontSize + delta, 10, 46);
        reset.setText(fontSize + " px");
        applyLayout();
    }

    /** Updates reader sizing and scroll geometry after the layout changes. */
    private void applyLayout() {
        if (loading || closed.get()) {
            return;
        }
        view.getEngine().executeScript("""
                (() => {
                  document.body.style.fontSize = '%dpx';
                  const target = document.querySelector('[data-archiver-paragraph="%d"]');
                  if (target) target.scrollIntoView(true);
                  else window.scrollTo(0,0);
                })()
                """.formatted(fontSize, block));
    }

    /** Observes viewport changes used for reading-position persistence. */
    private void observeScroll() {
        if (loading || closed.get()) {
            return;
        }
        Object value = view.getEngine().executeScript(VISIBLE_BLOCK);
        if (value instanceof Number number && number.intValue() >= 0 && number.intValue() != block) {
            block = number.intValue();
            record();
        }
    }

    /** Records the anchor corresponding to the current chapter viewport. */
    private void record() {
        var fragments = book.chapters().get(unit.get()).paragraphs();
        String fingerprint = block < 0 ? "" : fragments.get(block).anchor();
        tracker.moved(new Anchor(unit.get(), block, 0, 0, fingerprint));
    }

    /** Releases the resources held by EPUB pane. */
    void close() {
        if (closed.get()) return;
        closed.set(true);
        toolbar.close();
        view.getEngine().getLoadWorker().cancel();
        view.getEngine().loadContent("");
    }
}
