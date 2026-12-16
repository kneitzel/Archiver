package de.neitzel.archiver.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Deterministic background scan, reader and profile tests. */
class ScanAndScaleTest {
    /** Isolated archive and user profile. */
    @TempDir Path directory;

    /** Constructs a fixture. */
    ScanAndScaleTest() {}

    /** A committed search and a verified edit must finish while extraction remains paused.
     * @throws Exception on fixture or worker failure
     */
    @Test void searchAndTagWhileRebuilding() throws Exception {
        var root = Files.createDirectory(directory.resolve("root"));
        Files.writeString(root.resolve("Brief.RTF"), "{\\rtf1\\ansi Gr\\'fc\\'dfe \\u937? Reichstag}");
        try (var archive = new LocalArchive(root, false, directory.resolve("profile"));
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var entry = archive.refresh().entries().getFirst();
            assertTrue(archive.search("Grüße").containsKey(entry.id()));
            assertTrue(archive.search("Ω").containsKey(entry.id()));
            assertTrue(archive.search("rtf1").isEmpty());
            var paused = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var scan = executor.submit(() -> archive.refresh(true, message -> {
                if (message.startsWith("Volltextindex prüfen")) {
                    paused.countDown();
                    try { resume.await(); }
                    catch (InterruptedException stopped) { throw new CancellationException(); }
                }
            }));
            try {
                assertTrue(paused.await(5, TimeUnit.SECONDS));
                assertTrue(executor.submit(() -> archive.search("Reichstag")).get(3, TimeUnit.SECONDS).containsKey(entry.id()));
                assertEquals(1, executor.submit(() -> archive.readFolder("")).get(3, TimeUnit.SECONDS).files().size());
                assertEquals(List.of("Brief"), executor.submit(() -> archive.changeTag(entry, "Brief", true)).get(3, TimeUnit.SECONDS));
            } finally { resume.countDown(); }
            scan.get(5, TimeUnit.SECONDS);
            assertEquals(List.of("Brief"), archive.cachedSnapshot().orElseThrow().entries().getFirst().tags());
            assertThrows(CancellationException.class, () -> archive.refresh(true, message -> {
                if (message.startsWith("Volltextindex prüfen")) throw new CancellationException();
            }));
            assertTrue(archive.search("Reichstag").containsKey(entry.id()));
            archive.refresh();
            try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false);
                 var statement = db.createStatement()) {
                statement.executeUpdate("UPDATE indexed_documents SET status='Kein Volltext für dieses Format'");
                statement.executeUpdate("UPDATE document_text SET body='Old'");
            }
            archive.refresh();
            assertTrue(archive.search("Reichstag").containsKey(entry.id()));
            try (var reader = new LocalArchive(root, true)) {
                reader.refresh();
                assertTrue(reader.search("Reichstag").containsKey(entry.id()));
            }
            Files.writeString(root.resolve("Brief.RTF"), "bad");
            archive.refresh();
            assertTrue(archive.search("Reichstag").isEmpty());
            assertFalse(archive.search("Brief").isEmpty());
        }
    }

    /** Restores the size before a scan completes, while keeping uncertain edits local.
     * @throws Exception on fixture failure
     */
    @Test void earlyPreviewRestoresOnlyMatchingBytes() throws Exception {
        var root = Files.createDirectory(directory.resolve("root"));
        var profile = directory.resolve("profile");
        var path = Files.writeString(root.resolve("file.txt"), "A");
        try (var archive = new LocalArchive(root, false, profile)) {
            var entry = archive.refresh().entries().getFirst();
            archive.scale(entry, "txt").select(150);
            var trashed = archive.deletePaths(List.of(entry.path()));
            assertEquals(150, archive.scale(trashed.deletedEntries().getFirst(), "txt").value());
            var restored = archive.restoreTrash(trashed.trashItems().getFirst().id(), "", entry.name());
            assertEquals(150, archive.scale(restored.entries().getFirst(), "txt").value());
        }
        try (var reader = new LocalArchive(root, true, profile)) {
            var listing = reader.readFolder("").files().getFirst();
            var preview = reader.preview(listing);
            assertTrue(preview.provisional());
            var early = reader.scale(preview, "txt");
            assertEquals(150, early.value());
            early.select(250);
            assertEquals(150, reader.scale(preview, "txt").value());
            Files.writeString(path, "B");
            var changed = reader.preview(listing);
            assertEquals(100, reader.scale(changed, "txt").value());
            var verified = reader.refresh().entries().getFirst();
            early.promote(verified);
            assertEquals(100, reader.scale(verified, "txt").value());
        }
        awaitWrites();
    }

    /** Malformed and unwritable preference storage cannot prevent document display.
     * @throws Exception on fixture failure
     */
    @Test void unusableProfileFallsBackWithoutLosingTabChanges() throws Exception {
        var root = Files.createDirectory(directory.resolve("root"));
        var profile = directory.resolve("profile");
        Files.writeString(root.resolve("sample.txt"), "A");
        try (var archive = new LocalArchive(root, false, profile)) {
            var entry = archive.refresh().entries().getFirst();
            archive.scale(entry, "txt").select(125);
            awaitWrites();
            var damaged = directory.resolve("damaged");
            try (var paths = Files.walk(profile)) {
                var saved = paths.filter(path -> path.toString().endsWith(".scale")).findFirst().orElseThrow();
                var invalid = damaged.resolve(profile.relativize(saved));
                Files.createDirectories(invalid.getParent());
                Files.writeString(invalid, "broken");
            }
            assertEquals(100, new ViewScale(damaged, root, entry, "txt", entry.id()).value());
            var blocked = Files.writeString(directory.resolve("blocked"), "preserve");
            var tab = new ViewScale(blocked, root, entry, "txt", entry.id());
            tab.select(200);
            awaitWrites();
            assertEquals(200, tab.value());
            assertEquals(200, new ViewScale(blocked, root, entry, "txt", entry.id()).value());
            assertEquals("preserve", Files.readString(blocked));
            assertEquals(125, archive.scale(entry, "txt").value());
        }
    }

    /** Exercises promotion, duplicate files, rename, reset, read-only fallback and replacement.
     * @throws Exception on fixture failure
     */
    @Test void scaleUsesContentAndIdentity() throws Exception {
        var root = Files.createDirectory(directory.resolve("root"));
        var profile = directory.resolve("profile");
        var first = Files.writeString(root.resolve("file.txt"), "A");
        try (var archive = new LocalArchive(root, false, profile)) {
            var preview = archive.preview(archive.readFolder("").files().getFirst());
            var early = archive.scale(preview, "txt");
            early.select(150);
            assertFalse(Files.exists(profile));
            var entry = archive.refresh().entries().getFirst();
            var later = archive.scale(entry, "txt");
            later.select(200);
            early.promote(entry);
            assertEquals(200, archive.scale(entry, "txt").value());
            assertEquals(150, early.value());
            assertEquals(100, archive.scale(entry, "html").value());
            archive.move(entry, "", "renamed.txt");
            var renamed = archive.refresh().entries().getFirst();
            assertEquals(200, archive.scale(renamed, "txt").value());
            Files.copy(root.resolve("renamed.txt"), first);
            var copy = archive.refresh().entries().stream().filter(e -> e.name().equals("file.txt")).findFirst().orElseThrow();
            assertEquals(100, archive.scale(copy, "txt").value());
            early.select(100);
            assertEquals(100, archive.scale(renamed, "txt").value());
            Files.writeString(first, "B");
            var changed = archive.refresh().entries().stream().filter(e -> e.name().equals("file.txt")).findFirst().orElseThrow();
            assertEquals(100, archive.scale(changed, "txt").value());
        }
        var remote = Files.createDirectory(directory.resolve("remote"));
        Files.writeString(remote.resolve("same.txt"), "same");
        for (int pass = 0; pass < 2; pass++) try (var reader = new LocalArchive(remote, true, profile)) {
            var listing = reader.readFolder("").files().getFirst();
            assertEquals(pass == 0 ? 100 : 125, reader.scale(reader.preview(listing), "txt").value());
            var scale = reader.scale(reader.refresh().entries().getFirst(), "txt");
            assertEquals(pass == 0 ? 100 : 125, scale.value());
            scale.select(125);
            assertFalse(Files.exists(remote.resolve(LocalArchive.DATABASE_NAME)));
        }
        awaitWrites();
        try (var paths = Files.walk(profile)) {
            assertEquals(1, paths.filter(path -> path.toString().endsWith(".scale")).count());
        }
    }

    /** Waits for queued preferences before inspecting or removing a fixture.
     * @throws Exception on timeout
     */
    private static void awaitWrites() throws Exception {
        var written = new CompletableFuture<Void>();
        ViewScale.afterWrites(() -> written.complete(null));
        written.get(3, TimeUnit.SECONDS);
    }
}
