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

/** Persists reader anchors and resolves saved positions after a document is reopened or edited. */
public final class ReadingProgress {
    /** JSON codec used for the persisted or exchanged archive data. */
    private static final Gson JSON = new Gson();
    /** Archive session or root being accessed. */
    private final LocalArchive archive;
    /** Archive entry to inspect or modify. */
    private volatile LocalArchive.Entry entry;
    /** Connection or presentation profile selected by the caller. */
    private final Path profile;

    /**
     * Reader coordinates and content fingerprint identifying a passage within the document.
     *
     * @param unit reader unit containing the saved location
     * @param block position within the indexed unit of the document
     * @param x horizontal position within the rendered content
     * @param y vertical position within the rendered content
     * @param fingerprint content signature used to verify the local copy
     */
    public record Anchor(int unit, int block, double x, double y, String fingerprint) {}

    /**
     * Reading anchor and the time it was persisted.
     *
     * @param time time at which the state was captured
     * @param anchor saved location within a document
     */
    public record Saved(String time, Anchor anchor) {
        /**
         * Records a source anchor that can later identify the same reading location.
         *
         * @param anchor saved location within a document
         * @return reader anchor paired with its capture time
         */
        public static Saved capture(Anchor anchor) {
            return new Saved(Instant.now().toString(), anchor);
        }
    }

    /**
     * Known reading position and a possible earlier candidate awaiting reconciliation.
     *
     * @param position reader location or index within the current sequence
     * @param candidate possible match undergoing verification
     */
    record State(String position, String candidate) {}

    /** Storage boundary for saved reader positions. */
    @FunctionalInterface
    public interface Places {
        /**
         * Looks up the stored reading position for the selected document.
         *
         * @return ordered results
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        List<DocumentContent.Fragment> get() throws IOException;
    }

    /**
     * Resolved reading position with an optional notice explaining the outcome.
     *
     * @param anchor saved location within a document
     * @param notice message explaining position recovery to the reader
     */
    public record Restored(Anchor anchor, String notice) {}

    /**
     * Initializes the reading progress with the supplied archive.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param entry archive entry to inspect or modify
     * @param profile connection or presentation profile selected by the caller
     */
    public ReadingProgress(LocalArchive archive, LocalArchive.Entry entry, Path profile) {
        this.archive = archive;
        this.entry = entry;
        this.profile = profile.resolve(DocumentContent.fingerprint(archive.getRoot().toString()));
    }

    /** Accepts a newly verified identity without applying an old anchor to a live tab.
     * @param verified committed row
     */
    public void promote(LocalArchive.Entry verified) {
        if (entry.provisional() && !verified.provisional() && entry.path().equals(verified.path())
                && entry.digest() != null && entry.digest().equals(verified.digest())) entry = verified;
    }

    /**
     * Resolves the saved anchor against the current document content.
     *
     * @param beginning initial position of the operation
     * @param places document locations for search matches
     * @return the saved anchor against the current document content
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Saves the reading anchor with its timestamp.
     *
     * @param saved previously saved state or number of archived messages
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Updates a stored location after an archive document moves.
     *
     * @param from earlier anchor to relocate in the current document
     * @param places document locations for search matches
     * @return coordinates and content fingerprint of the resolved location
     */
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

    /**
     * Chooses the position with the most recent save time.
     *
     * @param first first candidate in the comparison
     * @param second second candidate in the comparison
     * @return true if the first position was saved later
     */
    static boolean newer(Saved first, Saved second) {
        return first != null && (second == null || Instant.parse(first.time()).isAfter(Instant.parse(second.time())));
    }

    /**
     * Reads a saved reader position from its serialized representation.
     *
     * @param value value to apply or decode
     * @return a saved reader position from its serialized representation
     */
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

    /**
     * Derives the user-profile key for a reader position under its path or identity.
     *
     * @param byIdentity whether to key the position by document identity instead of path
     * @return per-user storage path for the given document identity or archive path
     */
    private Path key(boolean byIdentity) {
        String section = byIdentity ? "id:" + entry.id() : "path:" + entry.path();
        return profile.resolve(DocumentContent.fingerprint(section + "\n" + entry.digest()) + ".json");
    }

    /**
     * Selects the more recently saved reading position.
     *
     * @param first first candidate in the comparison
     * @param second second candidate in the comparison
     * @return the more recently saved reading position
     */
    private static Saved newest(Saved first, Saved second) {
        return newer(first, second) ? first : second;
    }

    /**
     * Loads locally persisted reader positions.
     *
     * @param file file accessed by the operation
     * @return locally persisted reader positions
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static Saved load(Path file) throws IOException {
        return Files.notExists(file) ? null : decode(Files.readString(file));
    }

    /**
     * Finds the most recently saved per-user reading position.
     *
     * @return the most recently saved per-user reading position
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    Saved newestLocal() throws IOException {
        return newest(load(key(true)), load(key(false)));
    }

    /**
     * Serializes the saved reader anchor for persistence.
     *
     * @param saved previously saved state or number of archived messages
     * @return serialized reader state suitable for persistent storage
     */
    static String encode(Saved saved) {
        return JSON.toJson(saved);
    }
}
