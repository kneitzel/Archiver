package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import java.util.Collection;
import javafx.application.Platform;
import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.layout.BorderPane;

/** Shows metadata and editable tags for the currently selected document. */
final class DocumentDetails extends BorderPane implements AutoCloseable {
    /** Callback for applying an added or removed tag to the active document. */
    @FunctionalInterface
    interface TagChange {
        /**
         * Applies the selected document to the details view.
         *
         * @param editor control or model used to edit the selected item
         * @param tag label to assign, find or remove
         * @param add whether to add the tag instead of removing it
         */
        void apply(DocumentDetails editor, String tag, boolean add);
    }

    /** Archive session or root being accessed. */
    private final LocalArchive archive;
    /** JavaFX content being installed or managed. */
    private final DocumentFxml view;
    /** State captured for subsequent processing. */
    private final DocumentDetailsForm.State state;

    /**
     * Initializes the document details with the supplied archive.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param entry archive entry to inspect or modify
     * @param busy observable flag blocking conflicting actions while work is running
     * @param changeTag callback that adds or removes an assigned tag
     */
    DocumentDetails(LocalArchive archive, Entry entry, ObservableBooleanValue busy,
                    TagChange changeTag) {
        this.archive = archive;
        view = DocumentFxml.load("DocumentDetails.fxml", new DocumentDetailsForm.Model(entry, busy,
                (tag, add) -> changeTag.apply(this, tag, add)));
        state = (DocumentDetailsForm.State) view.view().getViewModel();
        setId("document-details");
        setCenter(view.view().getRoot());
    }

    /**
     * Returns archive session or root being accessed for document details.
     *
     * @return archive session or root being accessed for document details
     */
    LocalArchive archive() {
        return archive;
    }

    /**
     * Retrieves the archive entry currently displayed by the details form.
     *
     * @return the archive entry currently displayed by the details form
     */
    Entry entry() {
        return state.entryProperty().get();
    }

    /**
     * Replaces the details view's current document.
     *
     * @param entry archive entry to inspect or modify
     */
    void showEntry(Entry entry) {
        state.entryProperty().set(entry);
        state.tagProperty().set("");
    }

    /**
     * Supplies the current entry, suggestions and editing permission to the details state.
     *
     * @param current state or entry presently selected
     * @param known values already registered in the catalog or model
     * @param canEdit whether tag changes are permitted when the current document is present
     * @param busy observable flag blocking conflicting actions while work is running
     */
    void update(Entry current, Collection<String> known, boolean canEdit, ObservableBooleanValue busy) {
        state.update(current, known, canEdit);
    }

    /** Clears the editable tag input after an accepted change. */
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

    /** {@inheritDoc} */
    @Override
    public void close() {
        view.close();
    }
}
