package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.preview.ExampleWindow;
import de.neitzel.fx.control.HtmlViewer;
import de.neitzel.fx.docking.*;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.util.Subscription;

/** Two ordinary HTML document tabs with the archive's tag catalogue, isolated in a sample directory. */
public final class DocumentTabExamples implements PreviewProvider<ExampleWindow, ApplicationContext> {
    public Class<ExampleWindow> modelType() { return ExampleWindow.class; }

    public PreviewSession<ExampleWindow, ApplicationContext> open(String id) throws Exception {
        if (!"archive-window-documents".equals(id)) throw new IllegalArgumentException(id);
        var session = new Session(Files.createTempDirectory("archiver-document-tabs-"));
        try {
            session.add("Rechnung.html", "Rechnung RE-042", "Büromaterial · 48,00 €", "Beleg offen");
            session.add("Lieferschein.html", "Lieferschein LS-018", "Wareneingang · 3 Archivkartons", "Beleg geprüft");
            return session;
        } catch (Exception | Error failure) {
            session.close();
            throw failure;
        }
    }

    private static final class Session implements PreviewSession<ExampleWindow, ApplicationContext> {
        private final Path directory;
        private final ExampleWindow window = new ExampleWindow(this::openTabs);
        private final ApplicationContext context = new ApplicationContext(ArchiveWindowController.class);
        private final Map<String, Entry> entries = new LinkedHashMap<>();
        private final Map<String, DocumentViews.Prepared> documents = new LinkedHashMap<>();
        private final List<DocumentDetails> details = new ArrayList<>();
        private final List<HtmlViewer> viewers = new ArrayList<>();
        private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        private Subscription loads = Subscription.EMPTY;
        private LocalArchive archive;

        Session(Path directory) { this.directory = directory; }

        void add(String name, String title, String body, String tag) throws Exception {
            Files.writeString(directory.resolve(name), "<!doctype html><meta charset='utf-8'><h1>" + title + "</h1><p>" + body + "</p>");
            if (archive == null) archive = LocalArchive.openForBrowsing(directory, true);
            var entry = new Entry(name, "", name, "html", Instant.parse("2026-11-24T09:00:00Z"),
                    true, name, List.of(tag), "", "", null, "Indiziert", "");
            entries.put(name, entry);
            documents.put(name, DocumentViews.prepare(archive, entry, null));
        }

        private void openTabs(DockingManager manager, ArchiveWindowModel.Destinations areas) {
            for (var entry : entries.values()) {
                var editor = new DocumentDetails(archive, entry, busy, this::changeTag);
                var tabView = documents.get(entry.name()).view(editor);
                var viewer = (HtmlViewer) tabView.content().lookup("#html-document");
                viewers.add(viewer);
                loads = loads.and(viewer.loadingProperty().subscribe((old, loading) -> {
                    if (!loading) Platform.runLater(this::checkReady);
                }));
                details.add(editor);
                var tab = new Dockable(new DockableId(entry.name()), tabView.content());
                tab.setTitle(entry.name());
                tab.setOnClosed(() -> {
                    details.remove(editor);
                    tabView.close().run();
                });
                manager.open(tab, DockTarget.area(areas.documents()));
            }
            refreshDetails();
            manager.activate(new DockableId(entries.keySet().iterator().next()));
            Platform.runLater(this::checkReady);
        }

        private void checkReady() {
            if (ready.isDone()) return;
            for (var viewer : viewers) {
                if (viewer.isLoading()) return;
                if (viewer.getError() != null) {
                    ready.completeExceptionally(viewer.getError());
                    return;
                }
            }
            ready.complete(null);
        }

        private void changeTag(DocumentDetails editor, String tag, boolean add) {
            var entry = editor.entry();
            var tags = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            tags.addAll(entry.tags());
            if (add) tags.add(tag); else tags.remove(tag);
            entries.put(entry.name(), entry.withTags(List.copyOf(tags)));
            refreshDetails();
            if (add) editor.clearInput();
        }

        private void refreshDetails() {
            var known = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            entries.values().forEach(entry -> known.addAll(entry.tags()));
            details.forEach(editor -> editor.update(entries.get(editor.entry().name()), known, true, busy));
        }

        public ExampleWindow model() { return window; }
        public ApplicationContext context() { return context; }
        public CompletionStage<Void> ready() { return ready; }

        public void close() throws Exception {
            ready.cancel(false);
            loads.unsubscribe();
            try {
                window.releaseWindowControls();
                if (archive != null) archive.close();
            } finally {
                try (var files = Files.list(directory)) {
                    for (var file : files.toList()) Files.delete(file);
                }
                Files.delete(directory);
            }
        }
    }
}
