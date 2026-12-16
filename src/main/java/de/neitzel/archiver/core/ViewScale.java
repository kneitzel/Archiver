package de.neitzel.archiver.core;

import de.neitzel.archiver.core.LocalArchive.Entry;
import de.neitzel.archiver.document.DocumentContent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Independent tab scale with ordered per-user persistence. Only explicit commands schedule a write. */
public final class ViewScale {
    /** Supported relative sizes. */
    public static final List<Integer> PERCENT = List.of(75, 100, 125, 150, 200, 250);
    /** Last choice, including an explicit reset.
     * @param sequence order of the user action
     * @param value percent or EPUB pixel size
     */
    private record Choice(long sequence, int value) {}
    /** Orders actions across tabs even when a preview is promoted later. */
    private static final AtomicLong SEQUENCE = new AtomicLong();
    /** Shared pending and most recently selected sizes. */
    private static final ConcurrentHashMap<Path, Choice> LATEST = new ConcurrentHashMap<>();
    /** Serial non-daemon writer drains on normal exit and retires when idle. */
    private static final ScheduledThreadPoolExecutor WRITER = writer();
    /** Parent directory for this user and archive. */
    private final Path directory;
    /** Entry whose bytes were prepared. */
    private Entry entry;
    /** Discriminator for incompatible viewers. */
    private final String kind;
    /** Current tab choice. */
    private Choice choice;

    /** Constructs the persistence queue.
     * @return executor that drains outstanding writes at exit
     */
    private static ScheduledThreadPoolExecutor writer() {
        var executor = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon(false).name("archiver-scale").factory());
        executor.setKeepAliveTime(1, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /** Reads the initial choice on the document preparation worker.
     * @param profile local reading profile
     * @param root canonical archive directory
     * @param entry verified document or preview
     * @param kind viewer kind
     * @param storedId matching catalog identity for initial lookup, or null for a path-based preference
     */
    ViewScale(Path profile, Path root, Entry entry, String kind, String storedId) {
        this.entry = entry;
        this.kind = kind;
        directory = profile.resolve(DocumentContent.fingerprint(root.toString())).resolve("zoom");
        choice = new Choice(0, standard());
        if (entry.digest() == null) return;
        var file = file(storedId);
        try {
            if (Files.isRegularFile(file) && Files.size(file) < 16) {
                int saved = Integer.parseInt(Files.readString(file).strip());
                if (valid(saved)) choice = new Choice(0, saved);
            }
        } catch (IOException | NumberFormatException invalid) {
            System.getLogger(ViewScale.class.getName()).log(System.Logger.Level.WARNING, "Ungültiger Zoomwert", invalid);
        }
        choice = LATEST.getOrDefault(file, choice);
    }

    /** Derives the profile name without storing archive paths or document names.
     * @param storedId durable identity or null for a path-based preference
     * @return user-local scale file
     */
    private Path file(String storedId) {
        String identity = storedId == null ? "path:" + entry.path() : "id:" + storedId;
        return directory.resolve(DocumentContent.fingerprint("v1\n" + kind + "\n" + identity + "\n" + entry.digest()) + ".scale");
    }

    /** Returns the reader default.
     * @return pixels for EPUB, percent for all other readers
     */
    public int standard() { return kind.equals("epub") ? 18 : 100; }

    /** Checks viewer-specific bounds.
     * @param size requested size
     * @return whether the viewer supports it
     */
    private boolean valid(int size) {
        return kind.equals("epub") ? size >= 10 && size <= 46 && size % 2 == 0 : PERCENT.contains(size);
    }

    /** Returns the size of this tab.
     * @return scale or font size
     */
    public int value() { return choice.value(); }

    /** Records an explicit user command, including a reset.
     * @param size selected size
     */
    public void select(int size) {
        if (!valid(size)) throw new IllegalArgumentException("Invalid scale");
        choice = new Choice(SEQUENCE.incrementAndGet(), size);
        remember();
    }

    /** Enables future saves only after the listing and the prepared bytes agree.
     * @param verified committed identity
     */
    public void promote(Entry verified) {
        if (entry.provisional() && !verified.provisional() && entry.path().equals(verified.path())
                && entry.digest() != null && entry.digest().equals(verified.digest())) {
            entry = verified;
            if (choice.sequence() > 0) remember();
        }
    }

    /** Schedules a completion callback after previously enqueued choices.
     * @param done callback on the writer
     */
    static void afterWrites(Runnable done) { WRITER.schedule(done, 150, TimeUnit.MILLISECONDS); }

    /** Coalesces rapid changes without letting an older tab overwrite a newer choice. */
    private void remember() {
        if (entry.provisional() || entry.digest() == null) return;
        var target = file(entry.firstSeen() == null ? null : entry.id());
        var selected = choice;
        if (LATEST.merge(target, selected, (a, b) -> a.sequence() > b.sequence() ? a : b) != selected) return;
        WRITER.schedule(() -> {
            if (LATEST.get(target) != selected) return;
            try {
                if (selected.value() == standard()) {
                    Files.deleteIfExists(target);
                    return;
                }
                Files.createDirectories(directory);
                var temp = Files.createTempFile(directory, "zoom-", ".tmp");
                try {
                    Files.writeString(temp, Integer.toString(selected.value()));
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
            } catch (IOException failure) {
                System.getLogger(ViewScale.class.getName()).log(System.Logger.Level.WARNING, "Zoom konnte nicht gespeichert werden", failure);
            }
        }, 150, TimeUnit.MILLISECONDS);
    }
}
