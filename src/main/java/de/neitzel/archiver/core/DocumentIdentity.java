package de.neitzel.archiver.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reconciles file observations with stored document identities, including rename and content-change cases. */
final class DocumentIdentity {
    /**
     * File path, content digest and policy result collected during inventory.
     *
     * @param path location of the file or archive entry
     * @param digest content fingerprint used to match document versions
     * @param allowed whether the effective folder policy admits this file
     */
    record Observation(String path, String digest, boolean allowed) {}

    /**
     * Reconciled catalog rows and files that violate effective folder policy.
     *
     * @param rows rows in the order supplied by the caller
     * @param violations entries disallowed by the effective folder policy
     */
    record Result(Map<String, ArchiveCatalog.Row> rows, long violations) {}

    /**
     * Matches observations with stored identities while preserving tags and reading progress.
     *
     * @param known values already registered in the catalog or model
     * @param observations current filesystem paths, digests and policy results
     * @param now reference time used for the current decision
     * @return counts and state produced by the completed operation
     */
    static Result reconcile(Map<String, ArchiveCatalog.Row> known, List<Observation> observations,
                            Instant now) {
        var active = known.values().stream().filter(row -> !row.retired())
                .collect(Collectors.toMap(ArchiveCatalog.Row::path, Function.identity()));
        var observed = observations.stream().collect(Collectors.toMap(Observation::path, Function.identity()));
        var missingByDigest = active.values().stream()
                .filter(row -> row.digest() != null && !observed.containsKey(row.path()))
                .collect(Collectors.groupingBy(ArchiveCatalog.Row::digest));
        var newByDigest = observations.stream().filter(file -> file.digest() != null && !active.containsKey(file.path()))
                .collect(Collectors.groupingBy(Observation::digest));

        var rows = new LinkedHashMap<>(known);
        var identified = new HashSet<String>();
        long violations = 0;
        for (var file : observations) {
            var previous = active.get(file.path());
            var identity = previous;
            if (previous != null && previous.digest() != null && file.digest() != null
                    && !previous.digest().equals(file.digest())) {
                identity = null;
            } else if (previous == null && file.digest() != null) {
                var missing = missingByDigest.getOrDefault(file.digest(), List.of());
                if (missing.size() == 1 && newByDigest.get(file.digest()).size() == 1) {
                    identity = missing.getFirst();
                }
            }
            if (!file.allowed() && (identity == null || identity.allowed())) {
                violations++;
            }
            var row = identity == null
                    ? newRow(file, now, List.of())
                    : identity.observedAt(file.path(), file.digest() == null ? identity.digest() : file.digest(), file.allowed());
            identified.add(row.id());
            rows.put(row.id(), row);
        }
        for (var old : active.values()) {
            if (!identified.contains(old.id())) {
                rows.put(old.id(), old.retiredCopy());
            }
        }
        return new Result(rows, violations);
    }

    /**
     * Creates a catalog identity for a newly discovered document.
     *
     * @param file inventory observation used to create a catalog identity
     * @param now reference time used for the current decision
     * @param tags labels associated with the document
     * @return a catalog identity for a newly discovered document
     */
    static ArchiveCatalog.Row newRow(Observation file, Instant now, List<String> tags) {
        return new ArchiveCatalog.Row(UUID.randomUUID().toString(), file.path(), file.digest(),
                now, file.allowed(), false, tags, null, null);
    }

    /**
     * Captures the current instant at the millisecond resolution of the catalog.
     *
     * @return the current instant at the millisecond resolution of the catalog
     */
    static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Normalizes assigned labels and removes empty or duplicate tags.
     *
     * @param tags labels associated with the document
     * @return ordered results
     */
    static List<String> tags(Collection<String> tags) {
        return tags.stream().map(String::strip).filter(tag -> !tag.isEmpty()).distinct().sorted().toList();
    }

    /**
     * Streams the file through SHA-256, honoring the supplied progress checkpoint when present.
     *
     * @param file file accessed by the operation
     * @return encoded content digest
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static String digest(Path file) throws IOException {
        return digest(file, () -> {}, new byte[8192]);
    }

    /**
     * Streams the file through SHA-256, honoring the supplied progress checkpoint when present.
     *
     * @param file file accessed by the operation
     * @param checkpoint last synchronized server state
     * @param bytes raw message or resource bytes
     * @return encoded content digest
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static String digest(Path file, Runnable checkpoint, byte[] bytes) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
                var sink = new DigestOutputStream(java.io.OutputStream.nullOutputStream(), sha)) {
            for (int read; (read = input.read(bytes)) != -1;) {
                sink.write(bytes, 0, read);
                checkpoint.run();
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    /** Restricts construction to the static operations on this type. */
    private DocumentIdentity() {}
}
