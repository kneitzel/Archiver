package de.neitzel.archiver.ui;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.fxdesigner.preview.PreviewProvider;
import de.neitzel.fxdesigner.preview.PreviewSession;
import de.neitzel.injection.ApplicationContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Each import draft sees its own real source, archive folders and occupied destination name. */
public final class ImportExamples implements PreviewProvider<ImportForm.Draft, ApplicationContext> {
    public Class<ImportForm.Draft> modelType() { return ImportForm.Draft.class; }

    public PreviewSession<ImportForm.Draft, ApplicationContext> open(String id) throws Exception {
        if (!List.of("import-free", "import-collision", "import-busy").contains(id)) {
            throw new IllegalArgumentException("Unknown import example " + id);
        }
        Path directory = Files.createTempDirectory("archiver-import-preview-");
        LocalArchive archive = null;
        try {
            var root = Files.createDirectory(directory.resolve("Archiv"));
            var receipts = Files.createDirectory(root.resolve("Belege"));
            Files.writeString(receipts.resolve("Rechnung.md"), "Bereits archiviert");
            var source = Files.writeString(directory.resolve("Rechnung.md"), "Neuer Beleg");
            archive = LocalArchive.openForBrowsing(root, true);
            var listing = archive.readFolder("");
            var folders = List.of(listing.folder(), listing.directories().getFirst());
            var initial = folders.get(id.equals("import-collision") ? 1 : 0);
            return new Session(id, directory, new ImportForm.Draft(archive, source, folders, initial),
                    new ImportContext());
        } catch (Exception failure) {
            try {
                try {
                    if (archive != null) archive.close();
                } finally {
                    deleteDirectory(directory);
                }
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private record Session(String id, Path directory, ImportForm.Draft model, ImportContext context)
            implements PreviewSession<ImportForm.Draft, ApplicationContext> {
        public CompletionStage<Void> ready() {
            var draft = context.form.getDraft();
            if (id.equals("import-collision")) draft.nameProperty().set("Rechnung.md");
            if (id.equals("import-busy") && draft.beginImport() == null) {
                throw new IllegalStateException("Expected an available import destination");
            }
            return CompletableFuture.completedFuture(null);
        }

        public void close() throws Exception {
            try {
                model.archive().close();
            } finally {
                deleteDirectory(directory);
            }
        }
    }

    /** The managed View creates a fresh controller in this session's context. */
    private static final class ImportContext extends ApplicationContext {
        private ImportForm form;

        ImportContext() { super(ImportForm.class); }

        @Override
        public <T> T createComponent(Class<? extends T> type) {
            T component = super.createComponent(type);
            if (component instanceof ImportForm created) form = created;
            return component;
        }
    }

    private static void deleteDirectory(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
