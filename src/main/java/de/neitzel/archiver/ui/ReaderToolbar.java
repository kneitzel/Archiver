package de.neitzel.archiver.ui;

import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import javafx.beans.binding.BooleanExpression;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.value.ObservableStringValue;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.util.StringConverter;
import javafx.util.Subscription;

/** Creates navigation and playback controls shared by the document readers. */
@Singleton
@ViewModelClass(ReaderToolbar.State.class)
public final class ReaderToolbar implements HasViewModel, AutoCloseable {

    /** Creates an instance of {@code ReaderToolbar}. */
    public ReaderToolbar() {}

    /** FXML button for previous in the reader toolbar view. */
    @FXML Button previous;
    /** FXML text field for page number in the reader toolbar view. */
    @FXML private TextField pageNumber;
    /** FXML label for page count in the reader toolbar view. */
    @FXML private Label pageCount;
    /** Scale factor used to render the current PDF page. */
    @FXML private ChoiceBox<String> zoom;
    /** FXML choice box for chapters in the reader toolbar view. */
    @FXML private ChoiceBox<Integer> chapters;
    /** FXML button for smaller in the reader toolbar view. */
    @FXML private Button smaller;
    /** FXML button for larger in the reader toolbar view. */
    @FXML private Button larger;
    /** FXML button for playback in the reader toolbar view. */
    @FXML private Button playback;
    /** Callback or permission needed to release the operation. */
    private Subscription release = Subscription.EMPTY;

    /**
     * Reader navigation commands with position display and toolbar configuration callback.
     *
     * @param previous reader command for moving to the preceding item
     * @param next next value or navigation action
     * @param position reader location or index within the current sequence
     * @param configure callback or setting controlling configuration
     */
    record Navigation(Command previous, Command next, ObservableStringValue position,
                      Consumer<ReaderToolbar> configure) {}

    /**
     * Creates bounded previous and next commands for a picture gallery.
     *
     * @param index observable zero-based position used by navigation commands
     * @param count number of matching entries
     * @param available observable condition enabling the action
     * @param go callback for navigating to the requested position
     * @param position reader location or index within the current sequence
     * @return bounded gallery navigation and its position label
     */
    static Navigation pictures(ReadOnlyIntegerProperty index, int count, BooleanExpression available,
                               IntConsumer go, ObservableStringValue position) {
        return navigation(index, count, available, go, position, bar -> {});
    }

    /**
     * Creates navigation commands and the observable position label for the reader.
     *
     * @param index observable zero-based position used by navigation commands
     * @param count number of matching entries
     * @param available observable condition enabling the action
     * @param go callback for navigating to the requested position
     * @param position reader location or index within the current sequence
     * @param configure callback or setting controlling configuration
     * @return previous and next commands with an observable position display
     */
    private static Navigation navigation(ReadOnlyIntegerProperty index, int count, BooleanExpression available,
                                 IntConsumer go, ObservableStringValue position, Consumer<ReaderToolbar> configure) {
        var previous = new Command(available.and(index.greaterThan(0)), () -> go.accept(index.get() - 1));
        var next = new Command(available.and(index.lessThan(count - 1)), () -> go.accept(index.get() + 1));
        return new Navigation(previous, next, position, configure);
    }

    /**
     * Creates page-navigation commands for the PDF reader.
     *
     * @param page page being requested or displayed
     * @param pages available page count or page records
     * @param available observable condition enabling the action
     * @param go callback for navigating to the requested position
     * @param zoomChanged callback that changes PDF rendering scale
     * @return page-navigation commands for the PDF reader
     */
    static Navigation pdf(ReadOnlyIntegerProperty page, int pages, BooleanExpression available,
                          IntConsumer go, DoubleConsumer zoomChanged) {
        return pdf(page, pages, available, go, zoomChanged, 100);
    }

    /** Creates page controls with a restored percentage before subscribing to user changes.
     * @param page current page
     * @param pages number of pages
     * @param available navigation permission
     * @param go navigate to page
     * @param zoomChanged receives user selections
     * @param initial percentage
     * @return configured navigation
     */
    static Navigation pdf(ReadOnlyIntegerProperty page, int pages, BooleanExpression available,
                          IntConsumer go, DoubleConsumer zoomChanged, int initial) {
        return navigation(page, pages, available, go, null, bar -> {
            bar.pageCount.setText("von " + pages);
            if (pages == 0) bar.pageNumber.setDisable(true);
            else bar.pageNumber.disableProperty().bind(available.not());
            var showPage = page.subscribe(n -> bar.pageNumber.setText(n.intValue() < 0 ? "" : Integer.toString(n.intValue() + 1)));
            bar.pageNumber.setOnAction(event -> {
                String text = bar.pageNumber.getText().strip();
                bar.pageNumber.setText(Integer.toString(page.get() + 1));
                try {
                    int target = Integer.parseInt(text);
                    if (target >= 1 && target <= pages) go.accept(target - 1);
                } catch (NumberFormatException ignored) { /* Keep the current page. */ }
            });
            bar.zoom.getItems().setAll("75 %", "100 %", "125 %", "150 %", "200 %", "250 %");
            bar.zoom.setValue(initial + " %");
            var changeZoom = bar.zoom.valueProperty().subscribe((before, after) -> {
                if (after != null) zoomChanged.accept(Double.parseDouble(after.substring(0, after.indexOf(' '))) / 100);
            });
            bar.release = Subscription.combine(showPage, changeZoom, () -> {
                bar.pageNumber.disableProperty().unbind();
                bar.pageNumber.setOnAction(null);
            });
        });
    }

    /**
     * Creates chapter-navigation commands for the EPUB reader.
     *
     * @param unit reader unit containing the saved location
     * @param labels ordered labels presented for navigation
     * @param available observable condition enabling the action
     * @param go callback for navigating to the requested position
     * @param resize callback that changes EPUB font size
     * @return chapter-navigation commands for the EPUB reader
     */
    static Navigation epub(ReadOnlyIntegerProperty unit, List<String> labels, BooleanExpression available,
                           IntConsumer go, IntConsumer resize) {
        return navigation(unit, labels.size(), available, go, null, bar -> {
            for (int i = 0; i < labels.size(); i++) bar.chapters.getItems().add(i);
            bar.chapters.setConverter(new StringConverter<>() {
                @Override public String toString(Integer index) { return index == null ? "" : labels.get(index); }
                @Override public Integer fromString(String value) { throw new UnsupportedOperationException(); }
            });
            var showChapter = unit.subscribe(n -> bar.chapters.setValue(n.intValue()));
            var changeChapter = bar.chapters.valueProperty().subscribe((before, after) -> {
                if (after != null && after != unit.get()) go.accept(after);
            });
            bar.smaller.setOnAction(event -> resize.accept(-2));
            bar.larger.setOnAction(event -> resize.accept(2));
            bar.release = Subscription.combine(showChapter, changeChapter, () -> {
                bar.smaller.setOnAction(null);
                bar.larger.setOnAction(null);
            });
        });
    }

    /**
     * Creates navigation and playback commands for the gallery slideshow.
     *
     * @param index observable zero-based position used by navigation commands
     * @param count number of matching entries
     * @param available observable condition enabling the action
     * @param go callback for navigating to the requested position
     * @param playing observable slideshow playback state
     * @return gallery navigation connected to the slideshow playback action
     */
    static Navigation slideshow(ReadOnlyIntegerProperty index, int count, BooleanExpression available,
                                IntConsumer go, BooleanProperty playing) {
        return navigation(index, count, available, go, null, bar -> {
            bar.playback.disableProperty().bind(available.not());
            bar.playback.setOnAction(event -> playing.set(!playing.get()));
            var showPlayback = playing.subscribe(active ->
                    (active ? ArchiveIcons.PAUSE : ArchiveIcons.PLAY).install(bar.playback, active ? "Pause" : "Abspielen"));
            bar.release = showPlayback.and(() -> {
                bar.playback.disableProperty().unbind();
                bar.playback.setOnAction(null);
            });
        });
    }

    /** {@inheritDoc} */
    @Override public void setViewModel(ViewModel viewModel) {
        ((State) viewModel).navigation.configure().accept(this);
    }

    /** {@inheritDoc} */
    @Override public void close() {
        release.unsubscribe();
    }

    /**
     * Registers navigation keystrokes for the active reader.
     *
     * @param view JavaFX content being installed or managed
     * @param previous reader command for moving to the preceding item
     * @param next next value or navigation action
     */
    static void installReaderShortcuts(Node view, Command previous, Command next) {
        view.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (!event.isShortcutDown() || event.isShiftDown() || event.isAltDown()
                    || event.getTarget() instanceof TextInputControl) return;
            if (event.getCode() == KeyCode.LEFT) previous.execute();
            else if (event.getCode() == KeyCode.RIGHT) next.execute();
            else return;
            event.consume();
        });
    }

    /** View model exposing observable values and commands for reader toolbar. */
    public static final class State extends ViewModel {
        /** Reader navigation model bound to the toolbar. */
        private final Navigation navigation;

        /**
         * Initializes the state for reader toolbar with the supplied navigation.
         *
         * @param navigation reader navigation model bound to the toolbar
         */
        State(Navigation navigation) {
            super(navigation);
            this.navigation = navigation;
        }

        /**
         * Exposes previous to the reader toolbar caller.
         *
         * @return the command bound to this action
         */
        public Command getPrevious() {
            return navigation.previous();
        }

        /**
         * Exposes next to the reader toolbar caller.
         *
         * @return the command bound to this action
         */
        public Command getNext() {
            return navigation.next();
        }

        /**
         * Exposes observable position for bindings in reader toolbar.
         *
         * @return the observable position used by the view
         */
        public ObservableStringValue positionProperty() {
            return navigation.position();
        }
    }
}
