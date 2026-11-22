package de.neitzel.archiver.core;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import lombok.Getter;

public final class LocalArchive implements AutoCloseable {
    public static final String DATABASE_NAME = "archiver.sqlite";
    public static final String DISALLOWED_FORMAT = "Format im Ordner nicht erlaubt";
    private static final Set<String> DATABASE_FILES = Set.of(
            DATABASE_NAME, DATABASE_NAME + "-journal", DATABASE_NAME + "-wal", DATABASE_NAME + "-shm");

    @Getter private final Path root;
    @Getter private final boolean readOnly;
    private final Path database;
    private final Path readingProfile;
    private Map<String, ArchiveCatalog.Row> lastReadOnlyEntries;
    private Connection readOnlyIndex;

    public record Folder(String path, String parent, String name, FolderRules rules) {}

    public record Entry(String path, String folder, String name, String extension,
                        Instant firstSeen, boolean allowed, String id, List<String> tags,
                        String position, String positionToResolve, String digest, String searchStatus) {
        Entry searchStatus(String status) {
            return new Entry(path, folder, name, extension, firstSeen, allowed, id, tags, position,
                    positionToResolve, digest, status);
        }
    }

    public record Pending(String id, String formerPath, Instant firstSeen, List<String> tags, String position) {}

    public record Snapshot(List<Folder> folders, List<Entry> entries, long newViolations,
                           List<Pending> pending) {}

    public record RuleImpact(long files, int folders) {}

    public record ImportPreview(String folder, String name, String freeName, boolean allowed,
                                String message) {}

    private record Observed(String path, String folder, String name, String extension, boolean allowed) {}

    private record Inventory(List<Folder> folders, List<Observed> entries) {}

    @FunctionalInterface
    private interface CatalogEdit {
        void apply(Map<String, ArchiveCatalog.Row> rows) throws IOException;
    }

    public LocalArchive(Path root, boolean readOnly) throws IOException {
        this(root, readOnly, de.neitzel.core.config.ApplicationDirectories
                .configurationDirectory("Archiver").resolve("reading"));
    }

    LocalArchive(Path root, boolean readOnly, Path readingProfile) throws IOException {
        this.readingProfile = readingProfile;
        this.root = root.toRealPath();
        if (!Files.isDirectory(this.root)) {
            throw new IOException("Bitte ein Archivverzeichnis auswählen: " + root);
        }
        database = this.root.resolve(DATABASE_NAME);
        if (Files.exists(database, LinkOption.NOFOLLOW_LINKS)
                && !Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Keine reguläre Archivdatenbank: " + database);
        }
        this.readOnly = readOnly || !Files.isWritable(this.root)
                || (Files.exists(database) && !Files.isWritable(database));
    }

    public synchronized Snapshot refresh() throws IOException, SQLException {
        return refresh(false);
    }

    public synchronized Snapshot rebuildSearchIndex() throws IOException, SQLException {
        return refresh(true);
    }

    private Snapshot refresh(boolean rebuild) throws IOException, SQLException {
        if (readOnly) {
            var before = lastReadOnlyEntries;
            if (before == null) {
                before = Map.of();
                if (!Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) {
                    try (var connection = ArchiveCatalog.open(database, true)) {
                        before = ArchiveCatalog.entries(connection);
                    }
                }
            }
            var inventory = inventory();
            var observed = observations(inventory);
            var result = DocumentIdentity.reconcile(before, observed, null);
            if (readOnlyIndex == null) {
                readOnlyIndex = DriverManager.getConnection("jdbc:sqlite::memory:");
                DocumentIndex.create(readOnlyIndex);
            }
            readOnlyIndex.setAutoCommit(false);
            Snapshot snapshot;
            try {
                if (rebuild) {
                    DocumentIndex.clear(readOnlyIndex);
                }
                snapshot = index(readOnlyIndex, inventory, observed, result);
                readOnlyIndex.commit();
            } catch (SQLException | RuntimeException failure) {
                readOnlyIndex.rollback();
                throw failure;
            } finally {
                readOnlyIndex.setAutoCommit(true);
            }
            lastReadOnlyEntries = result.rows();
            return snapshot;
        }
        // Check a new archive's rules before creating any files there.
        var initial = Files.notExists(database, LinkOption.NOFOLLOW_LINKS) ? inventory() : null;
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var before = ArchiveCatalog.entries(connection);
            var inventory = initial == null ? inventory() : initial;
            var observed = observations(inventory);
            var result = DocumentIdentity.reconcile(before, observed, DocumentIdentity.now());
            mergeLocalReadingPositions(inventory, observed, result);
            ArchiveCatalog.mailFirstSeen(connection, result.rows());
            ArchiveCatalog.reconcile(connection, before, result.rows());
            if (rebuild) {
                DocumentIndex.clear(connection);
            }
            var snapshot = index(connection, inventory, observed, result);
            connection.commit();
            return snapshot;
        }
    }

    public synchronized Map<String, SearchResult> search(String query) throws SQLException {
        if (readOnly) {
            return readOnlyIndex == null ? Map.of() : DocumentIndex.search(readOnlyIndex, query);
        }
        try (var connection = ArchiveCatalog.open(database, true)) {
            return DocumentIndex.search(connection, query);
        }
    }

    @Override public synchronized void close() throws SQLException {
        if (readOnlyIndex != null) {
            readOnlyIndex.close();
            readOnlyIndex = null;
        }
    }

    public ReadingProgress readingProgress(Entry entry) {
        return new ReadingProgress(this, entry, readingProfile);
    }

    private void mergeLocalReadingPositions(Inventory inventory, List<DocumentIdentity.Observation> observed,
                                            DocumentIdentity.Result result) {
        if (!Files.isDirectory(readingProfile)) {
            return;
        }
        for (var entry : snapshot(inventory, observed, result).entries()) {
            if (entry.digest() == null || (!entry.extension().equals("pdf") && !entry.extension().equals("epub"))) {
                continue;
            }
            var row = result.rows().get(entry.id());
            try {
                var progress = readingProgress(entry);
                var local = progress.newestLocal();
                if (ReadingProgress.newer(local, ReadingProgress.decode(row.position()))) {
                    result.rows().put(row.id(), row.metadata(row.tags(), ReadingProgress.encode(local), null));
                }
            } catch (IOException ignored) {
                // Opening the archive is independent of an unavailable local profile.
            }
        }
    }

    public Path documentPath(Entry entry) throws IOException {
        Path path = root.resolve(entry.path()).normalize();
        if (!path.startsWith(root) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !path.equals(path.toRealPath())
                || (entry.digest() != null && !entry.digest().equals(DocumentIdentity.digest(path)))) {
            throw staleEntry();
        }
        return path;
    }

    public void markMailFolder(Path path) throws IOException {
        writable();
        var destination = mailDirectory(path);
        var current = FolderRules.read(destination.directory());
        if (!current.mail()) {
            new FolderRules(true, current.description(), current.base(), current.add(), current.remove())
                    .write(destination.directory());
        }
    }

    public void checkMailPlacement(Path path) throws IOException {
        writable();
        var destination = mailDirectory(path);
        if (!destination.formats().mail()) {
            throw new IOException("Der Zielordner gehört zu keinem Mail-Teilbaum.");
        }
        requireAllowed(destination, "eml");
    }

    public void checkMailAccount(Path path) throws IOException {
        writable();
        if (!FolderRules.read(mailDirectory(path).directory()).mail()) {
            throw new IOException("Der Kontoordner ist nicht mehr als Mail-Teilbaum konfiguriert.");
        }
    }

    private Placement.Destination mailDirectory(Path path) throws IOException {
        var directory = path.toAbsolutePath().normalize();
        if (!directory.startsWith(root) || directory.equals(root)) {
            throw new IOException("Mailkonten benötigen einen eigenen Unterordner im Archiv.");
        }
        return Placement.destination(root, key(directory), false);
    }

    public synchronized String namingRules(Folder folder) throws IOException {
        return NamingRules.readEditor(Placement.destination(root, folder.path(), false).directory());
    }

    public synchronized void saveNamingRules(Folder folder, String previous, String text) throws IOException {
        writable();
        var directory = Placement.destination(root, folder.path(), false).directory();
        if (!NamingRules.readEditor(directory).equals(previous)) {
            throw changedRules();
        }
        NamingRules.writeEditor(directory, text);
    }

    public synchronized ImportPreview previewImport(Path source, String selectedFolder,
            boolean followFolderRule, String manualName) throws IOException {
        String original = source.getFileName().toString();
        String extension = FolderRules.extension(original);
        String stem = Placement.stem(original);
        var initial = Placement.destination(root, selectedFolder, true);
        var destination = initial;
        var match = NamingRules.match(initial.names(), stem);
        String message = "";
        if (followFolderRule && !match.folder().isBlank()) {
            try {
                for (var part : match.folder().split("/", -1)) {
                    Placement.checkedName(part);
                }
                var suggested = Placement.destination(root, key(initial.directory().resolve(match.folder())), true);
                requireAllowed(suggested, extension);
                destination = suggested;
            } catch (IOException e) {
                message = "Unterordnervorschlag übersprungen. " + e.getMessage();
            }
        }
        var effective = NamingRules.match(destination.names(), stem);
        String name;
        try {
            name = manualName != null ? manualName : Placement.suggestedName(original, effective);
            Placement.file(root, destination.directory(), name);
            requireSameExtension(original, name);
        } catch (IOException e) {
            if (manualName != null) {
                return new ImportPreview(key(destination.directory()), manualName, null, false, e.getMessage());
            }
            name = original;
            message = message.isEmpty() ? e.getMessage() : message + " " + e.getMessage();
            try {
                Placement.file(root, destination.directory(), name);
            } catch (IOException invalidOriginal) {
                return new ImportPreview(key(destination.directory()), name, null, false, invalidOriginal.getMessage());
            }
        }
        boolean allowed = destination.formats().allows(extension);
        var free = Placement.availableName(destination.directory(), name);
        if (!allowed) {
            message = (message.isEmpty() ? "" : message + " ") + DISALLOWED_FORMAT + ".";
        }
        return new ImportPreview(key(destination.directory()), name, free, allowed, message);
    }

    public synchronized void importFile(Path source, String folder, String name, List<String> tags)
            throws IOException, SQLException {
        writable();
        var original = source.toRealPath();
        if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Keine reguläre Quelldatei: " + source);
        }
        requireSameExtension(source.getFileName().toString(), name);
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var before = ArchiveCatalog.entries(connection);
            var destination = Placement.destination(root, folder, false);
            requireAllowed(destination, FolderRules.extension(name));
            var target = Placement.file(root, destination.directory(), name);
            checkFree(target);
            var after = new LinkedHashMap<>(before);
            var previous = activeAt(before, key(target));
            if (previous != null) {
                after.put(previous.id(), previous.retiredCopy());
            }
            var staged = Files.createTempFile(destination.directory(), ".archiver-import-", ".tmp");
            try {
                Files.copy(original, staged, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                var digest = DocumentIdentity.digest(staged);
                var entry = DocumentIdentity.newRow(
                        new DocumentIdentity.Observation(key(target), digest, true),
                        DocumentIdentity.now(), DocumentIdentity.tags(tags));
                after.put(entry.id(), entry);
                ArchiveCatalog.reconcile(connection, before, after);
                // The destination is checked again by the publishing operation, without replacement.
                requireAllowed(Placement.destination(root, folder, false), FolderRules.extension(name));
                publish(staged, target);
                try {
                    connection.commit();
                } catch (SQLException e) {
                    revertNewFile(target, digest, e);
                    throw e;
                }
            } finally {
                Files.deleteIfExists(staged);
            }
        }
    }

    public synchronized void move(Entry entry, String folder, String name) throws IOException, SQLException {
        writable();
        requireSameExtension(entry.name(), name);
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var before = ArchiveCatalog.entries(connection);
            var row = requireActive(before, entry);
            var source = root.resolve(row.path());
            var destination = Placement.destination(root, folder, false);
            var target = Placement.file(root, destination.directory(), name);
            if (target.equals(source)) {
                return;
            }
            requireAllowed(destination, FolderRules.extension(name));
            checkFree(target);
            var after = new LinkedHashMap<>(before);
            var previousDestination = activeAt(before, key(target));
            if (previousDestination != null) {
                after.put(previousDestination.id(), previousDestination.retiredCopy());
            }
            after.put(row.id(), row.observedAt(key(target), row.digest(), true));
            ArchiveCatalog.reconcile(connection, before, after);
            requireAllowed(Placement.destination(root, folder, false), FolderRules.extension(name));
            // Publish without replacement before removing the original path.
            publish(source, target);
            try {
                Files.delete(source);
            } catch (IOException e) {
                revertNewFile(target, row.digest(), e);
                throw e;
            }
            try {
                connection.commit();
            } catch (SQLException e) {
                try {
                    publish(target, source);
                    Files.delete(target);
                } catch (IOException failure) {
                    e.addSuppressed(failure);
                }
                throw e;
            }
        }
    }

    public synchronized void setTags(Entry entry, List<String> tags) throws IOException, SQLException {
        edit(rows -> {
            var row = requireActive(rows, entry);
            rows.put(row.id(), row.metadata(DocumentIdentity.tags(tags), row.position(), row.positionToResolve()));
        });
    }

    synchronized ReadingProgress.State readingState(Entry entry) throws SQLException {
        if (readOnly) {
            return new ReadingProgress.State(entry.position(), entry.positionToResolve());
        }
        try (var connection = ArchiveCatalog.open(database, true)) {
            var row = ArchiveCatalog.find(connection, entry.id());
            return row == null || row.retired() ? new ReadingProgress.State(entry.position(), entry.positionToResolve())
                    : new ReadingProgress.State(row.position(), row.positionToResolve());
        }
    }

    synchronized void writeReadingPosition(Entry entry, String position) throws IOException, SQLException {
        writable();
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var row = ArchiveCatalog.find(connection, entry.id());
            if (row == null || !Objects.equals(row.digest(), entry.digest())) {
                throw staleEntry();
            }
            if (ReadingProgress.newer(ReadingProgress.decode(position), ReadingProgress.decode(row.position()))) {
                ArchiveCatalog.writePosition(connection, entry.id(), position);
            }
            connection.commit();
        }
    }

    public synchronized void saveReadingPosition(Entry entry, String position) throws IOException, SQLException {
        edit(rows -> {
            var row = requireActive(rows, entry);
            rows.put(row.id(), row.metadata(row.tags(), position, null));
        });
    }

    public synchronized void assign(Pending from, Entry to, boolean tags, boolean position)
            throws IOException, SQLException {
        edit(rows -> {
            var old = requirePending(rows, from);
            var target = requireActive(rows, to);
            var merged = new ArrayList<>(target.tags());
            if (tags) {
                merged.addAll(old.tags());
            }
            var selectedPosition = position ? pendingPosition(old) : null;
            boolean sameBytes = old.digest() != null && old.digest().equals(target.digest());
            String current = target.position();
            String candidate = target.positionToResolve();
            if (selectedPosition != null) {
                if (sameBytes && old.position() != null) {
                    current = old.position();
                    candidate = null;
                } else {
                    candidate = selectedPosition;
                }
            }
            rows.remove(old.id());
            var remainder = old.metadata(tags ? List.of() : old.tags(),
                    position ? null : old.position(), position ? null : old.positionToResolve());
            if (!remainder.tags().isEmpty() || pendingPosition(remainder) != null) {
                var deferred = sameBytes ? remainder.detach() : remainder;
                rows.put(deferred.id(), deferred);
            }
            if (sameBytes) {
                rows.remove(target.id());
                target = old.observedAt(target.path(), target.digest(), target.allowed());
            }
            rows.put(target.id(), target.metadata(DocumentIdentity.tags(merged), current, candidate));
        });
    }

    public synchronized void discard(Pending pending) throws IOException, SQLException {
        edit(rows -> rows.remove(requirePending(rows, pending).id()));
    }

    private void edit(CatalogEdit edit) throws IOException, SQLException {
        writable();
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var before = ArchiveCatalog.entries(connection);
            var after = new LinkedHashMap<>(before);
            edit.apply(after);
            ArchiveCatalog.reconcile(connection, before, after);
            connection.commit();
        }
    }

    private ArchiveCatalog.Row requireActive(Map<String, ArchiveCatalog.Row> rows, Entry entry) throws IOException {
        var row = rows.get(entry.id());
        if (row == null || row.retired() || !row.path().equals(entry.path())) {
            throw staleEntry();
        }
        var source = root.resolve(row.path());
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || !source.equals(source.toRealPath())
                || !Objects.equals(row.digest(), DocumentIdentity.digest(source))) {
            throw staleEntry();
        }
        return row;
    }

    private static ArchiveCatalog.Row activeAt(Map<String, ArchiveCatalog.Row> rows, String path) {
        return rows.values().stream().filter(row -> !row.retired() && row.path().equals(path))
                .findFirst().orElse(null);
    }

    private static ArchiveCatalog.Row requirePending(Map<String, ArchiveCatalog.Row> rows, Pending pending)
            throws IOException {
        var row = rows.get(pending.id());
        if (row == null || !row.retired()) {
            throw staleEntry();
        }
        return row;
    }

    private static IOException staleEntry() {
        return new IOException("Der Archiveintrag hat sich geändert. Bitte das Archiv neu einlesen.");
    }

    private static void requireSameExtension(String original, String name) throws IOException {
        if (!FolderRules.extension(original).equals(FolderRules.extension(name))) {
            throw new IOException("Die Dateiendung muss erhalten bleiben.");
        }
    }

    private static void requireAllowed(Placement.Destination destination, String extension) throws IOException {
        if (!destination.formats().allows(extension)) {
            throw new IOException(DISALLOWED_FORMAT + ": " + destination.directory());
        }
    }

    private static void checkFree(Path target) throws FileAlreadyExistsException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(target.toString(), null, "Der Dateiname ist bereits belegt.");
        }
    }

    private static void publish(Path source, Path target) throws IOException {
        try {
            Files.createLink(target, source);
        } catch (FileAlreadyExistsException e) {
            throw e;
        } catch (UnsupportedOperationException | FileSystemException e) {
            Files.copy(source, target);
        }
    }

    private static void revertNewFile(Path target, String digest, Exception error) {
        try {
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    && digest.equals(DocumentIdentity.digest(target))) {
                Files.delete(target);
            }
        } catch (IOException failure) {
            error.addSuppressed(failure);
        }
    }

    private void writable() throws IOException {
        if (readOnly) {
            throw new IOException("Das Archiv ist schreibgeschützt.");
        }
    }

    public synchronized RuleImpact previewRules(Folder folder, FolderRules replacement)
            throws IOException {
        var inventory = inventory();
        requireCurrentFolder(inventory, folder);
        var rules = new HashMap<String, FolderRules.Effective>();
        for (var current : inventory.folders()) {
            var local = current.path().equals(folder.path()) ? replacement : current.rules();
            rules.put(current.path(), local.applyTo(parentRules(rules, current)));
        }
        long count = 0;
        var folders = new HashSet<String>();
        for (var entry : inventory.entries()) {
            if (entry.allowed() && !rules.get(entry.folder()).allows(entry.extension())) {
                count++;
                folders.add(entry.folder());
            }
        }
        return new RuleImpact(count, folders.size());
    }

    public synchronized void saveRules(Folder folder, FolderRules replacement) throws IOException {
        writable();
        var directory = root.resolve(folder.path()).normalize();
        if (!directory.startsWith(root) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.equals(directory.toRealPath())
                || !folder.rules().equals(FolderRules.read(directory))) {
            throw changedRules();
        }
        replacement.write(directory);
    }

    private Inventory inventory() throws IOException {
        var folders = new ArrayList<Folder>();
        var entries = new ArrayList<Observed>();
        var rules = new HashMap<String, FolderRules.Effective>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                var local = FolderRules.read(directory);
                boolean isRoot = directory.equals(root);
                var name = directory.getFileName();
                var folder = new Folder(key(directory), isRoot ? null : key(directory.getParent()),
                        name == null ? directory.toString() : name.toString(), local);
                folders.add(folder);
                rules.put(folder.path(), local.applyTo(parentRules(rules, folder)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                var name = file.getFileName().toString();
                var folder = key(file.getParent());
                if (attributes.isRegularFile() && !name.equals(FolderRules.FILE_NAME)
                        && !name.startsWith(".archiver-import-") && !name.startsWith(".archiver-rules-")
                        && !(folder.isEmpty() && isCatalogFile(name))) {
                    var extension = FolderRules.extension(name);
                    entries.add(new Observed(key(file), folder, name, extension,
                            rules.get(folder).allows(extension)));
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return new Inventory(folders, entries);
    }

    static boolean isCatalogFile(String name) {
        return DATABASE_FILES.contains(name.toLowerCase(java.util.Locale.ROOT));
    }

    private List<DocumentIdentity.Observation> observations(Inventory inventory) throws IOException {
        var observations = new ArrayList<DocumentIdentity.Observation>(inventory.entries().size());
        for (var file : inventory.entries()) {
            var path = root.resolve(file.path());
            var first = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!first.isRegularFile() || !path.equals(path.toRealPath())) {
                throw new IOException("Datei wurde während des Einlesens geändert: " + file.path());
            }
            String digest;
            try {
                digest = DocumentIdentity.digest(path);
            } catch (IOException e) {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    throw e;
                }
                digest = null;
            }
            var last = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!last.isRegularFile() || first.size() != last.size()
                    || !first.lastModifiedTime().equals(last.lastModifiedTime())
                    || !Objects.equals(first.fileKey(), last.fileKey())) {
                throw new IOException("Datei wurde während des Einlesens geändert: " + file.path());
            }
            observations.add(new DocumentIdentity.Observation(file.path(), digest, file.allowed()));
        }
        return observations;
    }

    private Snapshot index(Connection connection, Inventory inventory,
                           List<DocumentIdentity.Observation> observed, DocumentIdentity.Result result)
            throws SQLException {
        var snapshot = snapshot(inventory, observed, result);
        var statuses = DocumentIndex.refresh(connection, root, snapshot.entries());
        var entries = snapshot.entries().stream().map(entry -> entry.searchStatus(statuses.get(entry.id()))).toList();
        return new Snapshot(snapshot.folders(), entries, snapshot.newViolations(), snapshot.pending());
    }

    private static Snapshot snapshot(Inventory inventory, List<DocumentIdentity.Observation> observed,
                                     DocumentIdentity.Result result) {
        var active = new HashMap<String, ArchiveCatalog.Row>();
        var pending = new ArrayList<Pending>();
        for (var row : result.rows().values()) {
            if (row.retired()) {
                pending.add(new Pending(row.id(), row.path(), row.firstSeen(), row.tags(), pendingPosition(row)));
            } else {
                active.put(row.path(), row);
            }
        }
        var entries = new ArrayList<Entry>(inventory.entries().size());
        for (int i = 0; i < inventory.entries().size(); i++) {
            var file = inventory.entries().get(i);
            var row = active.get(file.path());
            entries.add(new Entry(file.path(), file.folder(), file.name(), file.extension(),
                    row.firstSeen(), file.allowed(), row.id(), row.tags(), row.position(), row.positionToResolve(),
                    observed.get(i).digest(), ""));
        }
        return new Snapshot(List.copyOf(inventory.folders()), List.copyOf(entries), result.violations(),
                List.copyOf(pending));
    }

    private static String pendingPosition(ArchiveCatalog.Row row) {
        return row.position() == null ? row.positionToResolve() : row.position();
    }

    private String key(Path path) {
        return StreamSupport.stream(root.relativize(path).spliterator(), false)
                .map(Path::toString)
                .collect(Collectors.joining("/"));
    }

    private static FolderRules.Effective parentRules(Map<String, FolderRules.Effective> rules, Folder folder) {
        return folder.parent() == null ? FolderRules.Effective.ROOT : rules.get(folder.parent());
    }

    private static void requireCurrentFolder(Inventory inventory, Folder folder) throws IOException {
        if (inventory.folders().stream().noneMatch(candidate -> candidate.path().equals(folder.path())
                && Objects.equals(candidate.rules(), folder.rules()))) {
            throw changedRules();
        }
    }

    private static IOException changedRules() {
        return new IOException("Die Ordnerregeln wurden inzwischen geändert. Bitte das Archiv neu einlesen.");
    }
}
