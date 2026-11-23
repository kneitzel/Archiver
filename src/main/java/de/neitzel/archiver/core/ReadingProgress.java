package de.neitzel.archiver.core;

import com.google.gson.Gson;
import de.neitzel.archiver.document.DocumentContent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

public final class ReadingProgress {
    private static final Gson JSON = new Gson();
    private final LocalArchive archive;
    private final LocalArchive.Entry entry;
    private final Path profile;

    public record Anchor(int unit, int block, double x, double y, String fingerprint) {}

    public record Saved(String time, Anchor anchor) {
        public static Saved capture(Anchor anchor) {
            return new Saved(Instant.now().toString(), anchor);
        }
    }

    record State(String position, String candidate) {}

    @FunctionalInterface
    public interface Places {
        List<DocumentContent.Fragment> get() throws IOException;
    }

    public record Restored(Anchor anchor, String notice) {}

    public ReadingProgress(LocalArchive archive, LocalArchive.Entry entry, Path profile) {
        this.archive = archive;
        this.entry = entry;
        this.profile = profile.resolve(DocumentContent.fingerprint(archive.getRoot().toString()));
    }

    public synchronized Restored restore(Anchor beginning, Places places) throws IOException, SQLException {
        if (entry.provisional()) return new Restored(beginning, "");
        var state = archive.readingState(entry);
        var stored = decode(state.position());
        var local = newestLocal();
        if (newer(local, stored)) {
            if (!archive.isReadOnly()) {
                archive.writeReadingPosition(entry, encode(local));
            }
            return new Restored(local.anchor(), "");
        }

        var candidate = decode(state.candidate());
        if (state.candidate() != null) {
            Anchor matched = null;
            if (candidate != null && candidate.anchor().fingerprint() != null
                    && !candidate.anchor().fingerprint().isBlank()) {
                matched = relocate(candidate.anchor(), places.get());
            }
            save(Saved.capture(matched == null ? beginning : matched));
            return matched == null
                    ? new Restored(beginning, "Die frühere Lesestelle ist in dieser Ausgabe nicht eindeutig auffindbar.")
                    : new Restored(matched, "");
        }
        return new Restored(stored == null ? beginning : stored.anchor(), "");
    }

    public synchronized void save(Saved saved) throws IOException, SQLException {
        if (entry.provisional()) return;
        if (!archive.isReadOnly()) {
            archive.writeReadingPosition(entry, encode(saved));
            return;
        }
        var file = key(entry.firstSeen() != null);
        if (!newer(saved, load(file))) {
            return;
        }
        Files.createDirectories(file.getParent());
        var temporary = Files.createTempFile(file.getParent(), "reading-", ".json");
        try {
            Files.writeString(temporary, encode(saved));
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static Anchor relocate(Anchor from, List<DocumentContent.Fragment> places) {
        if (from.fingerprint() == null || from.fingerprint().isBlank()) {
            return null;
        }
        var matches = places.stream().filter(place -> place.anchor().equals(from.fingerprint())).limit(2).toList();
        if (matches.size() != 1) {
            return null;
        }
        var match = matches.getFirst();
        return new Anchor(match.unit(), match.block(), from.x(), from.y(), match.anchor());
    }

    static boolean newer(Saved first, Saved second) {
        return first != null && (second == null || Instant.parse(first.time()).isAfter(Instant.parse(second.time())));
    }

    static Saved decode(String value) {
        try {
            if (value == null) {
                return null;
            }
            var saved = JSON.fromJson(value, Saved.class);
            if (saved != null && saved.anchor() != null) {
                Instant.parse(saved.time());
                return saved;
            }
        } catch (RuntimeException ignored) {
            // Earlier schema versions could store an opaque position without a viewer identifier.
        }
        return null;
    }

    private Path key(boolean byIdentity) {
        String section = byIdentity ? "id:" + entry.id() : "path:" + entry.path();
        return profile.resolve(DocumentContent.fingerprint(section + "\n" + entry.digest()) + ".json");
    }

    private static Saved newest(Saved first, Saved second) {
        return newer(first, second) ? first : second;
    }

    private static Saved load(Path file) throws IOException {
        return Files.notExists(file) ? null : decode(Files.readString(file));
    }

    Saved newestLocal() throws IOException {
        return newest(load(key(true)), load(key(false)));
    }

    static String encode(Saved saved) {
        return JSON.toJson(saved);
    }
}
