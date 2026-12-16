package de.neitzel.archiver.ui;

import de.neitzel.archiver.document.PlainText;
import de.neitzel.fx.i18n.Messages;
import java.nio.charset.Charset;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.web.WebView;

/** Per-tab TXT encoding selection. The prepared bytes stay independent of the archive session. */
final class TextEncodingControl extends HBox implements AutoCloseable {
    /** Labels follow the current UI language. */
    private final Messages messages = MailLanguage.LANGUAGES.forClass(TextEncodingControl.class);
    /** Bounded bytes read by the preparation worker. */
    private final PlainText source;
    /** Same viewer across changes, retaining the tab's font scale. */
    private final WebView viewer;
    /** Explanations for empty, truncated or malformed input. */
    private final Label status;
    /** Only the latest request may update the tab. */
    private Task<PlainText.Decoded> pending;

    /** Installs the automatic result and the list of manual overrides.
     * @param source verified original bytes
     * @param initial automatic interpretation
     * @param viewer script-disabled TXT viewer
     * @param status document notice
     */
    TextEncodingControl(PlainText source, PlainText.Decoded initial, WebView viewer, Label status) {
        super(6);
        this.source = source;
        this.viewer = viewer;
        this.status = status;
        var label = new Label();
        label.textProperty().bind(messages.observable("viewer.encoding"));
        var choices = new ComboBox<String>();
        choices.setId("text-encoding");
        label.setLabelFor(choices);
        choices.accessibleTextProperty().bind(label.textProperty());
        choices.getItems().add("Auto (" + initial.charset().name() + ")");
        PlainText.ENCODINGS.forEach(encoding -> choices.getItems().add(encoding.name()));
        choices.getSelectionModel().selectFirst();
        choices.valueProperty().addListener((property, previous, selected) -> {
            if (selected != null) reload(selected.equals(choices.getItems().getFirst()) ? null : Charset.forName(selected));
        });
        setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(label, choices);
        display(initial, true);
    }

    /** Reinterprets the original input off the JavaFX application thread.
     * @param charset explicit choice, or null to return to automatic detection
     */
    private void reload(Charset charset) {
        if (pending != null) pending.cancel();
        var task = new Task<PlainText.Decoded>() {
            @Override protected PlainText.Decoded call() { return source.decode(charset); }
        };
        pending = task;
        task.setOnSucceeded(event -> {
            if (pending != task) return;
            pending = null;
            display(task.getValue(), charset == null);
        });
        task.setOnFailed(event -> {
            if (pending != task) return;
            pending = null;
            status.textProperty().bind(messages.observable("error.file"));
        });
        Thread.ofVirtual().name("archiver-text-encoding").start(task);
    }

    /** Updates only the preview and its notices.
     * @param decoded latest successful interpretation
     * @param automatic whether the user left detection enabled
     */
    private void display(PlainText.Decoded decoded, boolean automatic) {
        var preview = decoded.preview();
        String notice = null;
        if (preview.text().isEmpty()) notice = "viewer.empty";
        else if (decoded.replacements()) notice = "viewer.replacements";
        else if (automatic && decoded.charset().name().equals("windows-1252")) notice = "viewer.guess";
        status.textProperty().bind(Bindings.concat(
                notice == null ? "" : messages.observable(notice),
                source.truncated() && notice != null ? " " : "",
                source.truncated() ? messages.observable("viewer.truncated") : ""));
        viewer.getEngine().loadContent(DocumentViews.html(preview.body()));
    }

    /** Discards outstanding work when the tab closes. */
    @Override public void close() {
        if (pending != null) pending.cancel();
        pending = null;
        status.textProperty().unbind();
        viewer.getEngine().load(null);
    }
}
