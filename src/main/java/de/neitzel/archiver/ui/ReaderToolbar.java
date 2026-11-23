package de.neitzel.archiver.ui;

import de.neitzel.fx.view.Command;
import de.neitzel.fx.view.HasViewModel;
import de.neitzel.fx.view.ViewModel;
import de.neitzel.fx.view.ViewModelClass;
import jakarta.inject.Singleton;
import javafx.beans.value.ObservableStringValue;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

@Singleton
@ViewModelClass(ReaderToolbar.State.class)
public final class ReaderToolbar implements HasViewModel {

    @FXML private Button previous;
    @FXML private Button next;

    record Navigation(Command previous, Command next, String previousText, String nextText,
                      ObservableStringValue position) {
        Navigation(Command previous, Command next, String previousText, String nextText) {
            this(previous, next, previousText, nextText, null);
        }
    }

    @Override
    public void setViewModel(ViewModel viewModel) {
        var model = ((State) viewModel).navigation;
        ArchiveIcons.PREVIOUS.install(previous, model.previousText());
        ArchiveIcons.NEXT.install(next, model.nextText());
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
