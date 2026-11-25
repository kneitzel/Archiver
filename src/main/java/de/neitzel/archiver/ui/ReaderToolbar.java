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

@Singleton
@ViewModelClass(ReaderToolbar.State.class)
public final class ReaderToolbar implements HasViewModel, AutoCloseable {

    @FXML Button previous;
    @FXML private TextField pageNumber;
    @FXML private Label pageCount;
    @FXML private ChoiceBox<String> zoom;
    @FXML private ChoiceBox<Integer> chapters;
    @FXML private Button smaller, larger, playback;
    private Subscription release = Subscription.EMPTY;

    record Navigation(Command previous, Command next, ObservableStringValue position,
                      Consumer<ReaderToolbar> configure) {}

    static Navigation pictures(ReadOnlyIntegerProperty index, int count, BooleanExpression available,
                               IntConsumer go, ObservableStringValue position) {
        return navigation(index, count, available, go, position, bar -> {});
    }

    private static Navigation navigation(ReadOnlyIntegerProperty index, int count, BooleanExpression available,
                                 IntConsumer go, ObservableStringValue position, Consumer<ReaderToolbar> configure) {
        var previous = new Command(available.and(index.greaterThan(0)), () -> go.accept(index.get() - 1));
        var next = new Command(available.and(index.lessThan(count - 1)), () -> go.accept(index.get() + 1));
        return new Navigation(previous, next, position, configure);
    }

    static Navigation pdf(ReadOnlyIntegerProperty page, int pages, BooleanExpression available,
                          IntConsumer go, DoubleConsumer zoomChanged) {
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
            bar.zoom.setValue("100 %");
            var changeZoom = bar.zoom.valueProperty().subscribe((before, after) -> {
                if (after != null) zoomChanged.accept(Double.parseDouble(after.substring(0, after.indexOf(' '))) / 100);
            });
            bar.release = Subscription.combine(showPage, changeZoom, () -> {
                bar.pageNumber.disableProperty().unbind();
                bar.pageNumber.setOnAction(null);
            });
        });
    }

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

    @Override public void setViewModel(ViewModel viewModel) {
        ((State) viewModel).navigation.configure().accept(this);
    }

    @Override public void close() {
        release.unsubscribe();
    }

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

    public static final class State extends ViewModel {
        private final Navigation navigation;

        State(Navigation navigation) {
            super(navigation);
            this.navigation = navigation;
        }

        public Command getPrevious() {
            return navigation.previous();
        }

        public Command getNext() {
            return navigation.next();
        }

        public ObservableStringValue positionProperty() {
            return navigation.position();
        }
    }
}
