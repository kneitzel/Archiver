package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.EpubBook;
import de.neitzel.fx.view.Command;
import java.util.stream.IntStream;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.web.WebView;
import javafx.util.StringConverter;

final class EpubPane extends BorderPane {
    private static final String VISIBLE_BLOCK = """
            (() => {
              const blocks = [...document.querySelectorAll('[data-archiver-paragraph]')];
              const visible = blocks.find(block => block.getBoundingClientRect().bottom > 4);
              return visible ? Number(visible.dataset.archiverParagraph) : -1;
            })()
            """;

    private final WebView view = new WebView();
    private final EpubBook book;
    private final ReadingTracker tracker;
    private final DocumentFxml toolbar;
    private final ChoiceBox<Integer> chapters;
    private final SimpleIntegerProperty unit = new SimpleIntegerProperty();
    private final SimpleBooleanProperty closed = new SimpleBooleanProperty();
    private int block;
    private int fontSize = 18;
    private boolean userNavigated;
    private boolean updatingChapter;
    private boolean loading;

    EpubPane(EpubBook book, Anchor start, ReadingTracker tracker, Label status) {
        this.book = book;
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

        var previous = new Command(closed.not().and(unit.greaterThan(0)), () -> show(unit.get() - 1, 0, true));
        var next = new Command(closed.not().and(unit.lessThan(book.chapters().size() - 1)),
                () -> show(unit.get() + 1, 0, true));
        toolbar = DocumentFxml.load("EpubToolbar.fxml",
                new ReaderToolbar.Navigation(previous, next, "Voriges Kapitel", "Nächstes Kapitel"));
        var actions = toolbar.view().getRoot();
        @SuppressWarnings("unchecked")
        var chapterChoice = (ChoiceBox<Integer>) actions.lookup("#chapters");
        chapters = chapterChoice;
        chapters.getItems().setAll(IntStream.range(0, book.chapters().size()).boxed().toList());
        chapters.setConverter(new StringConverter<>() {
            @Override public String toString(Integer value) {
                return value == null ? "" : book.chapters().get(value).label();
            }
            @Override public Integer fromString(String value) {
                throw new UnsupportedOperationException();
            }
        });
        chapters.valueProperty().addListener((value, before, after) -> {
            if (!updatingChapter && after != null) {
                show(after, 0, true);
            }
        });
        var smaller = (Button) actions.lookup("#smaller");
        var larger = (Button) actions.lookup("#larger");
        ArchiveIcons.SMALLER_TEXT.install(smaller, "Kleinere Schrift");
        ArchiveIcons.LARGER_TEXT.install(larger, "Größere Schrift");
        smaller.setOnAction(event -> resize(-2));
        larger.setOnAction(event -> resize(2));
        ReaderToolbar.installReaderShortcuts(this, previous, next);
        setTop(actions);
        setCenter(view);
        show(Math.clamp(start.unit(), 0, book.chapters().size() - 1), start.block(), false);
    }

    private void show(int unit, int requestedBlock, boolean deliberate) {
        if (closed.get()) return;
        this.unit.set(unit);
        int count = book.chapters().get(unit).paragraphs().size();
        block = count == 0 ? -1 : Math.clamp(requestedBlock, 0, count - 1);
        userNavigated = deliberate;
        loading = true;
        updatingChapter = true;
        chapters.setValue(unit);
        updatingChapter = false;
        view.getEngine().loadContent(DocumentViews.html(book.chapters().get(unit).html()));
    }

    private void resize(int delta) {
        fontSize = Math.clamp(fontSize + delta, 10, 46);
        applyLayout();
    }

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

    private void record() {
        var fragments = book.chapters().get(unit.get()).paragraphs();
        String fingerprint = block < 0 ? "" : fragments.get(block).anchor();
        tracker.moved(new Anchor(unit.get(), block, 0, 0, fingerprint));
    }

    void close() {
        if (closed.get()) return;
        closed.set(true);
        toolbar.close();
        view.getEngine().getLoadWorker().cancel();
        view.getEngine().loadContent("");
    }
}
