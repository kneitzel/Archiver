package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import java.util.Collection;
import javafx.application.Platform;
import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.layout.BorderPane;

final class DocumentDetails extends BorderPane implements AutoCloseable {
    @FunctionalInterface
    interface TagChange {
        void apply(DocumentDetails editor, String tag, boolean add);
    }

    private final LocalArchive archive;
    private final DocumentFxml view;
    private final DocumentDetailsForm.State state;

    DocumentDetails(LocalArchive archive, Entry entry, ObservableBooleanValue busy,
                    TagChange changeTag) {
        this.archive = archive;
        view = DocumentFxml.load("DocumentDetails.fxml", new DocumentDetailsForm.Model(entry, busy,
                (tag, add) -> changeTag.apply(this, tag, add)));
        state = (DocumentDetailsForm.State) view.view().getViewModel();
        setId("document-details");
        setCenter(view.view().getRoot());
    }

    LocalArchive archive() {
        return archive;
    }

    Entry entry() {
        return state.entryProperty().get();
    }

    void showEntry(Entry entry) {
        state.entryProperty().set(entry);
        state.tagProperty().set("");
    }

    void update(Entry current, Collection<String> known, boolean canEdit, ObservableBooleanValue busy) {
        if (current != null) state.entryProperty().set(current);
        state.editableProperty().set(current != null && canEdit);
        state.suggestions().setAll(known.stream()
                .filter(tag -> entry().tags().stream().noneMatch(tag::equalsIgnoreCase)).toList());
    }

    void clearInput() {
        state.tagProperty().set("");
        Platform.runLater(() -> {
            var input = lookup("#tag-input");
            if (input == null || input.isDisabled()) return;
            var scene = input.getScene();
            if (scene != null && scene.getWindow() != null && scene.getWindow().isFocused()) {
                input.requestFocus();
            }
        });
    }

    @Override
    public void close() {
        view.close();
    }
}
