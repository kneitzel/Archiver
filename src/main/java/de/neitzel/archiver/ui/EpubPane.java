package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ReadingProgress.Anchor;
import de.neitzel.archiver.document.EpubBook;
import java.util.stream.IntStream;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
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
    private final Button previous = ArchiveIcons.PREVIOUS.button("Voriges Kapitel");
    private final Button next = ArchiveIcons.NEXT.button("Nächstes Kapitel");
    private final ChoiceBox<Integer> chapters = new ChoiceBox<>();
    private int unit;
    private int block;
    private int fontSize = 18;
    private boolean userNavigated;
    private boolean updatingChapter;
    private boolean loading;
    private boolean closed;

    EpubPane(EpubBook book, Anchor start, ReadingTracker tracker, Label status) {
        this.book = book;
        this.tracker = tracker;
        view.setContextMenuEnabled(false);
        view.getEngine().setCreatePopupHandler(options -> null);
        view.getEngine().getLoadWorker().stateProperty().addListener((value, before, after) -> {
            if (after == Worker.State.SUCCEEDED && !closed) {
                loading = false;
                applyLayout();
                if (userNavigated) {
                    record();
                }
            } else if (after == Worker.State.FAILED) {
                status.setText("EPUB-Kapitel konnte nicht angezeigt werden.");
            }
        });
        view.addEventFilter(ScrollEvent.SCROLL, event -> Platform.runLater(this::observeScroll));
        view.addEventFilter(MouseEvent.MOUSE_RELEASED, event -> Platform.runLater(this::observeScroll));
        view.addEventFilter(KeyEvent.KEY_RELEASED, event -> Platform.runLater(this::observeScroll));
        view.widthProperty().addListener((value, before, after) -> Platform.runLater(this::applyLayout));

        chapters.setAccessibleText("Kapitel");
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
        previous.setOnAction(event -> show(unit - 1, 0, true));
        next.setOnAction(event -> show(unit + 1, 0, true));
        var smaller = ArchiveIcons.SMALLER_TEXT.button("Kleinere Schrift");
        smaller.setOnAction(event -> resize(-2));
        var larger = ArchiveIcons.LARGER_TEXT.button("Größere Schrift");
        larger.setOnAction(event -> resize(2));
        var actions = new HBox(8, previous, next, chapters, smaller, larger);
        actions.setPadding(new Insets(8));
        setTop(actions);
        setCenter(view);
        show(Math.clamp(start.unit(), 0, book.chapters().size() - 1), start.block(), false);
    }

    private void show(int unit, int requestedBlock, boolean deliberate) {
        this.unit = unit;
        int count = book.chapters().get(unit).paragraphs().size();
        block = count == 0 ? -1 : Math.clamp(requestedBlock, 0, count - 1);
        userNavigated = deliberate;
        loading = true;
        updatingChapter = true;
        chapters.setValue(unit);
        updatingChapter = false;
        previous.setDisable(unit == 0);
        next.setDisable(unit + 1 == book.chapters().size());
        view.getEngine().loadContent(DocumentViews.html(book.chapters().get(unit).html()));
    }

    private void resize(int delta) {
        fontSize = Math.clamp(fontSize + delta, 10, 46);
        applyLayout();
    }

    private void applyLayout() {
        if (loading || closed) {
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
        if (loading || closed) {
            return;
        }
        Object value = view.getEngine().executeScript(VISIBLE_BLOCK);
        if (value instanceof Number number && number.intValue() >= 0 && number.intValue() != block) {
            block = number.intValue();
            record();
        }
    }

    private void record() {
        var fragments = book.chapters().get(unit).paragraphs();
        String fingerprint = block < 0 ? "" : fragments.get(block).anchor();
        tracker.moved(new Anchor(unit, block, 0, 0, fingerprint));
    }

    void close() {
        closed = true;
        view.getEngine().getLoadWorker().cancel();
        view.getEngine().loadContent("");
    }
}
