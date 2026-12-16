package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.ViewScale;
import java.util.function.DoubleConsumer;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;

/** Per-tab controls and keyboard shortcuts, confined to the reader subtree. */
final class ZoomControls extends HBox {
    /** Previous preset. */
    private final Button smaller = new Button("−");
    /** Current value and reset action. */
    private final Button reset = new Button();
    /** Next preset. */
    private final Button larger = new Button("+");
    /** Updates only the rendered document. */
    private final DoubleConsumer apply;
    /** Currently displayed file. */
    private ViewScale scale;

    /** Installs shortcuts on the tab, including when it moves between windows.
     * @param tab document root
     * @param scale initial value
     * @param apply content-only scaling function
     */
    ZoomControls(Node tab, ViewScale scale, DoubleConsumer apply) {
        super(4);
        this.apply = apply;
        smaller.setId("zoom-out");
        larger.setId("zoom-in");
        reset.setId("zoom-reset");
        smaller.setAccessibleText("Verkleinern");
        larger.setAccessibleText("Vergrößern");
        reset.setAccessibleText("Zoom zurücksetzen");
        smaller.setOnAction(event -> step(-1));
        larger.setOnAction(event -> step(1));
        reset.setOnAction(event -> step(0));
        getChildren().addAll(smaller, reset, larger);
        tab.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (!event.isShortcutDown() || event.isAltDown()) return;
            for (Node node = event.getTarget() instanceof Node target ? target : null; node != null; node = node.getParent()) {
                if (node instanceof TextInputControl input && input.isEditable()) return;
            }
            switch (event.getCode()) {
                case PLUS, ADD, EQUALS -> step(1);
                case MINUS, SUBTRACT -> step(-1);
                case DIGIT0, NUMPAD0 -> step(0);
                default -> { return; }
            }
            event.consume();
        });
        display(scale);
    }

    /** Installs the current image or document without saving a change.
     * @param next displayed file
     */
    void display(ViewScale next) {
        scale = next;
        int value = scale.value();
        smaller.setDisable(value == ViewScale.PERCENT.getFirst());
        larger.setDisable(value == ViewScale.PERCENT.getLast());
        reset.setText(value + " %");
        apply.accept(value / 100.0);
    }

    /** Applies a bounded step or reset.
     * @param direction negative, positive or zero to reset
     */
    private void step(int direction) {
        var sizes = ViewScale.PERCENT;
        int index = sizes.indexOf(scale.value()) + direction;
        if (index < 0 || index >= sizes.size()) return;
        scale.select(direction == 0 ? scale.standard() : sizes.get(index));
        display(scale);
    }
}
