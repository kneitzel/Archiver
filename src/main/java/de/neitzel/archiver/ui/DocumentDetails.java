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
    /** Promotes the live reader without recreating its view. */
    private java.util.function.Consumer<Entry> promotion = unused -> {};

    /** Connects reader state to the current or future verified identity.
     * @param accept callback receiving the verified row
     */
    void onVerified(java.util.function.Consumer<Entry> accept) {
        promotion = accept;
        accept.accept(entry());
    }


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
        this(archive, entry, busy, changeTag, "DocumentDetails.fxml");
    }

    /**
     * Binds the shared tag commands and suggestions to a document or a compact cell editor.
     *
     * @param archive owning archive session
     * @param entry file being edited
     * @param busy blocks editing during an archive operation
     * @param changeTag callback for persistent tag changes
     * @param resource FXML layout for the details form
     */
    DocumentDetails(LocalArchive archive, Entry entry, ObservableBooleanValue busy,
                    TagChange changeTag, String resource) {
        this.archive = archive;
        view = DocumentFxml.load(resource, new DocumentDetailsForm.Model(entry, busy,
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
        promotion.accept(entry);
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
        focusInput();
    }

    /** Returns focus to the input after the current edit has refreshed the chips. */
    void focusInput() {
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
