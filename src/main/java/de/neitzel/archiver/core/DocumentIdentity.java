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

final class DocumentIdentity {
    record Observation(String path, String digest, boolean allowed) {}

    record Result(Map<String, ArchiveCatalog.Row> rows, long violations) {}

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

    static ArchiveCatalog.Row newRow(Observation file, Instant now, List<String> tags) {
        return new ArchiveCatalog.Row(UUID.randomUUID().toString(), file.path(), file.digest(),
                now, file.allowed(), false, tags, null, null);
    }

    static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    static List<String> tags(Collection<String> tags) {
        return tags.stream().map(String::strip).filter(tag -> !tag.isEmpty()).distinct().sorted().toList();
    }

    static String digest(Path file) throws IOException {
        return digest(file, () -> {}, new byte[8192]);
    }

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

    private DocumentIdentity() {}
}
