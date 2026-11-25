package de.neitzel.archiver.core;

import com.google.gson.JsonObject;
import de.neitzel.archiver.document.DocumentMetadata;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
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
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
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

    public record FolderListing(Folder folder, List<Folder> directories, List<Entry> files) {}

    public record Entry(String path, String folder, String name, String extension,
                        Instant firstSeen, boolean allowed, String id, List<String> tags,
                        String position, String positionToResolve, String digest, String searchStatus, String subject,
                        DocumentMetadata metadata) {
        public Entry(String path, String folder, String name, String extension, Instant firstSeen, boolean allowed,
                     String id, List<String> tags, String position, String positionToResolve, String digest,
                     String searchStatus, String subject) {
            this(path, folder, name, extension, firstSeen, allowed, id, tags, position, positionToResolve,
                    digest, searchStatus, subject, DocumentMetadata.EMPTY);
        }

        public boolean provisional() { return id.startsWith("preview:"); }

        Entry indexed(DocumentIndex.Info info) {
            return new Entry(path, folder, name, extension, firstSeen, allowed, id, tags, position,
                    positionToResolve, digest, info.status(), info.subject() == null ? "" : info.subject(),
                    info.metadata() == null ? DocumentMetadata.EMPTY : info.metadata());
        }

        public Entry withTags(List<String> updated) {
            return new Entry(path, folder, name, extension, firstSeen, allowed, id, List.copyOf(updated), position,
                    positionToResolve, digest, searchStatus, subject, metadata);
        }
    }

    public record Pending(String id, String formerPath, Instant firstSeen, List<String> tags, String position) {}

    public record TrashItem(String id, String originalPath, String storagePath, Instant deletedAt,
                            boolean directory, String state, String error) {}

    public static boolean isDeleted(Entry entry) { return entry != null && entry.path().startsWith(TrashStore.DIRECTORY + "/"); }
    public static String originalPath(Entry entry) { return entry.folder().isEmpty() ? entry.name() : entry.folder() + "/" + entry.name(); }

    public record Snapshot(List<Folder> folders, List<Entry> entries, long newViolations,
                           List<Pending> pending, Set<String> serverBoundPaths,
                           List<Entry> deletedEntries, List<TrashItem> trashItems, Set<String> mailAccountRoots) {
        public Snapshot {
            serverBoundPaths = Set.copyOf(serverBoundPaths);
            deletedEntries = List.copyOf(deletedEntries);
            trashItems = List.copyOf(trashItems);
            mailAccountRoots = Set.copyOf(mailAccountRoots);
        }
        public Snapshot(List<Folder> folders, List<Entry> entries, long newViolations, List<Pending> pending,
                        Set<String> serverBoundPaths, List<Entry> deletedEntries, List<TrashItem> trashItems) {
            this(folders, entries, newViolations, pending, serverBoundPaths, deletedEntries, trashItems, Set.of());
        }
        public Snapshot(List<Folder> folders, List<Entry> entries, long newViolations, List<Pending> pending, Set<String> serverBoundPaths) {
            this(folders, entries, newViolations, pending, serverBoundPaths, List.of(), List.of());
        }
        public Snapshot(List<Folder> folders, List<Entry> entries, long newViolations, List<Pending> pending) {
            this(folders, entries, newViolations, pending, Set.of());
        }
        public boolean canMove(String path) {
            return serverBoundPaths.stream().noneMatch(bound -> bound.equals(path) || bound.startsWith(path + "/"));
        }
    }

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
        this(root, readOnly, readingProfileDirectory());
    }

    /** Starts a browsing session. The following refresh performs catalog recovery. */
    public static LocalArchive openForBrowsing(Path root, boolean readOnly) throws IOException {
        return new LocalArchive(root, readOnly, readingProfileDirectory(), false);
    }

    private static Path readingProfileDirectory() {
        return de.neitzel.core.config.ApplicationDirectories.configurationDirectory("Archiver").resolve("reading");
    }

    LocalArchive(Path root, boolean readOnly, Path readingProfile) throws IOException {
        this(root, readOnly, readingProfile, true);
    }

    private LocalArchive(Path root, boolean readOnly, Path readingProfile, boolean recover) throws IOException {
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
        if (recover) {
            try { TrashStore.recoverOnOpen(this); }
            catch (SQLException failure) { throw new IOException("Papierkorb konnte nicht geöffnet werden.", failure); }
        }
    }

    public synchronized Snapshot refresh() throws IOException, SQLException {
        return refresh(false, unused -> {});
    }

    public synchronized Snapshot rebuildSearchIndex() throws IOException, SQLException {
        return refresh(true, unused -> {});
    }

    public synchronized Snapshot refresh(boolean rebuild, Consumer<String> progress) throws IOException, SQLException {
        return refresh(rebuild, progress, () -> {});
    }

    public Snapshot refresh(boolean rebuild, Consumer<String> progress, Runnable checkpoint)
            throws IOException, SQLException {
        synchronized (this) {
            TrashStore.recover(this);
        }
        var inventory = inventory(progress, checkpoint);
        var observed = observations(inventory, progress, checkpoint);
        checkpoint.run();
        return reconcileScan(rebuild, progress, inventory, observed);
    }

    private synchronized Snapshot reconcileScan(boolean rebuild, Consumer<String> progress, Inventory inventory,
                                                List<DocumentIdentity.Observation> observed)
            throws IOException, SQLException {
        if (readOnly) {
            progress.accept("Lokalen Katalog öffnen …");
            var before = lastReadOnlyEntries;
            if (before == null) {
                before = Map.of();
                if (!Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) {
                    try (var connection = ArchiveCatalog.open(database, true)) {
                        before = ArchiveCatalog.entries(connection);
                    }
                }
            }
            progress.accept("Archiveinträge abgleichen …");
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
                snapshot = index(readOnlyIndex, inventory, observed, result, progress);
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
        progress.accept("Lokalen Katalog öffnen …");
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var before = ArchiveCatalog.entries(connection);
            progress.accept("Archiveinträge und Metadaten abgleichen …");
            var result = DocumentIdentity.reconcile(before, observed, DocumentIdentity.now());
            mergeLocalReadingPositions(inventory, observed, result);
            ArchiveCatalog.mailFirstSeen(connection, result.rows());
            ArchiveCatalog.reconcile(connection, before, result.rows());
            if (rebuild) {
                progress.accept("Volltextindex zurücksetzen …");
                DocumentIndex.clear(connection);
            }
            var snapshot = index(connection, inventory, observed, result, progress);
            progress.accept("Katalog und Ordneransicht speichern …");
            ArchiveCatalog.cacheFolders(connection, snapshot.folders());
            connection.commit();
            return snapshot;
        }
    }

    /** Lists one directory without reading document contents or locking the catalog. */
    public FolderListing readFolder(String relative) throws IOException {
        var destination = Placement.destination(root, relative, false);
        var directory = destination.directory();
        boolean atRoot = directory.equals(root);
        String folderPath = key(directory);
        var local = new Folder(folderPath, atRoot ? null : key(directory.getParent()),
                atRoot ? rootName() : directory.getFileName().toString(), FolderRules.read(directory));
        var children = new ArrayList<Folder>();
        var files = new ArrayList<Entry>();
        var unknown = new FolderRules(false, "", FolderRules.Base.INHERIT, Set.of(), Set.of());
        try (var listing = Files.newDirectoryStream(directory)) {
            for (var path : listing) {
                String name = path.getFileName().toString();
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                        && !TrashStore.internal(root, path) && !name.startsWith(".archiver-delete-")) {
                    children.add(new Folder(key(path), folderPath, name, unknown));
                } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && visibleFile(name, atRoot)) {
                    String extension = FolderRules.extension(name);
                    files.add(new Entry(key(path), folderPath, name, extension, null,
                            destination.formats().allows(extension), "preview:" + key(path), List.of(),
                            null, null, null, "Noch nicht indiziert", ""));
                }
            }
        }
        return new FolderListing(local, List.copyOf(children), List.copyOf(files));
    }

    private static boolean visibleFile(String name, boolean atRoot) {
        return !name.equals(FolderRules.FILE_NAME) && !name.startsWith(".archiver-import-")
                && !name.startsWith(".archiver-rules-") && !name.startsWith(".archiver-delete-")
                && !(atRoot && isCatalogFile(name));
    }

    public synchronized Optional<Snapshot> cachedSnapshot() throws SQLException {
        if (Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try (var connection = ArchiveCatalog.open(database, true)) {
            connection.setAutoCommit(false);
            return Optional.of(cachedSnapshot(connection));
        }
    }

    Snapshot cachedSnapshot(Connection connection) throws SQLException {
        var saved = ArchiveCatalog.folders(connection);
        var infos = DocumentIndex.cachedInfo(connection);
        var entries = new ArrayList<Entry>();
        var pending = new ArrayList<Pending>();
        var inferred = new LinkedHashMap<String, Folder>();
        if (saved.isEmpty()) addInferredFolder(inferred, "");
        for (var row : ArchiveCatalog.entries(connection).values()) {
            if (row.retired()) {
                pending.add(new Pending(row.id(), row.path(), row.firstSeen(), row.tags(), pendingPosition(row)));
                continue;
            }
            int slash = row.path().lastIndexOf('/');
            String folder = slash < 0 ? "" : row.path().substring(0, slash);
            String name = row.path().substring(slash + 1);
            if (saved.isEmpty()) addInferredFolder(inferred, folder);
            var entry = new Entry(row.path(), folder, name, FolderRules.extension(name),
                    row.firstSeen(), row.allowed(), row.id(), row.tags(), row.position(), row.positionToResolve(),
                    row.digest(), "", "");
            var info = infos.get(row.id());
            entries.add(info == null ? entry : entry.indexed(info));
        }
        List<Folder> folders;
        if (saved.isEmpty()) {
            folders = List.copyOf(inferred.values());
        } else {
            saved.replaceAll(folder -> folder.parent() == null
                    ? new Folder(folder.path(), null, rootName(), folder.rules()) : folder);
            folders = List.copyOf(saved);
        }
        return new Snapshot(folders, List.copyOf(entries), 0, List.copyOf(pending),
                ArchiveFiles.serverBoundPaths(connection), TrashStore.files(connection), TrashStore.items(connection),
                ArchiveFiles.mailAccountRoots(connection));
    }

    private void addInferredFolder(Map<String, Folder> folders, String path) {
        if (folders.containsKey(path)) return;
        int slash = path.lastIndexOf('/');
        String parent = path.isEmpty() ? null : slash < 0 ? "" : path.substring(0, slash);
        if (parent != null) addInferredFolder(folders, parent);
        String name = path.isEmpty() ? rootName() : path.substring(slash + 1);
        folders.put(path, new Folder(path, parent, name,
                new FolderRules(false, "", FolderRules.Base.INHERIT, Set.of(), Set.of())));
    }

    private String rootName() {
        return Objects.toString(root.getFileName(), root.toString());
    }

    public synchronized Map<String, SearchResult> search(String query) throws SQLException {
        return search(query, false);
    }

    public synchronized Map<String, SearchResult> search(String query, boolean includeDeleted) throws SQLException {
        if (readOnly) {
            if (readOnlyIndex == null) return Map.of();
            var found = new HashMap<>(DocumentIndex.search(readOnlyIndex, query));
            if (Files.exists(database)) try (var db = ArchiveCatalog.open(database, true)) {
                TrashStore.filterSearch(db, found, includeDeleted);
            }
            return Map.copyOf(found);
        }
        try (var connection = ArchiveCatalog.open(database, true)) {
            var found = new HashMap<>(DocumentIndex.search(connection, query));
            TrashStore.filterSearch(connection, found, includeDeleted);
            return Map.copyOf(found);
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

    public JsonObject displayProfiles() throws IOException {
        if (Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var db = ArchiveCatalog.open(database, true)) {
            return ArchiveCatalog.displayProfiles(db);
        } catch (SQLException | RuntimeException failure) {
            throw new IOException("Anzeigeprofile konnten nicht gelesen werden.", failure);
        }
    }

    public void updateDisplayProfiles(UnaryOperator<JsonObject> edit) throws IOException {
        writable();
        try (var db = ArchiveCatalog.open(database, false)) {
            db.setAutoCommit(false);
            var updated = edit.apply(ArchiveCatalog.displayProfiles(db));
            if (updated != null) ArchiveCatalog.saveDisplayProfiles(db, updated);
            db.commit();
        } catch (SQLException | RuntimeException failure) {
            throw new IOException("Anzeigeprofile konnten nicht gespeichert werden.", failure);
        }
    }

    public Path mailAccountPath(String relative) throws IOException {
        writable();
        var destination = root;
        for (String part : relative.strip().split("/", -1)) {
            destination = Placement.file(root, destination, part);
        }
        return destination;
    }

    @FunctionalInterface
    public interface MailFolderRegistration {
        void commit() throws SQLException;
    }

    public synchronized void registerMailFolder(Path path, MailFolderRegistration registration)
            throws IOException, SQLException {
        writable();
        var destination = mailDirectory(path);
        requireAllowed(destination, "eml");
        var directory = destination.directory();
        var config = directory.resolve(FolderRules.FILE_NAME);
        var previous = FolderRules.readJson(config);
        boolean existed = Files.exists(config, LinkOption.NOFOLLOW_LINKS);
        boolean changed = !FolderRules.string(previous, "type", "general").equals("mail");
        if (changed) {
            var data = previous.deepCopy();
            data.addProperty("type", "mail");
            FolderRules.writeJson(directory, data);
        }
        try {
            registration.commit();
        } catch (SQLException | RuntimeException failure) {
            if (changed) {
                try {
                    if (existed) FolderRules.writeJson(directory, previous);
                    else Files.delete(config);
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                }
            }
            throw failure;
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
        Path original;
        try {
            original = source.toRealPath();
        } catch (NoSuchFileException missing) {
            throw new IOException("Quelldatei „" + source.getFileName() + "“ fehlt.", missing);
        }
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
        TrashStore.recover(this);
        requireSameExtension(entry.name(), name);
        ArchiveFiles.move(this, List.of(entry.path()), folder, Map.of(entry.path(), name), entry);
    }

    /** Moves complete selections and updates identities and full-text data in the same transaction. */
    public synchronized Snapshot movePaths(List<String> paths, String folder) throws IOException, SQLException {
        writable();
        TrashStore.recover(this);
        return ArchiveFiles.move(this, paths, folder, Map.of(), null);
    }

    /** Moves local files/folders to the recoverable archive trash. */
    public synchronized Snapshot deletePaths(List<String> paths) throws IOException, SQLException {
        writable();
        return ArchiveFiles.delete(this, paths);
    }

    public synchronized Snapshot restoreTrash(String id, String folder, String name) throws IOException, SQLException {
        writable();
        return TrashStore.restore(this, id, folder, name);
    }

    public synchronized Snapshot emptyTrash() throws IOException, SQLException {
        writable();
        return TrashStore.empty(this);
    }

    public synchronized Snapshot purgeTrash(List<String> ids) throws IOException, SQLException {
        writable();
        return TrashStore.purge(this, ids);
    }

    public synchronized String availableRestoreName(TrashItem item, String folder) throws IOException {
        var destination = Placement.destination(root, folder, false);
        return Placement.availableName(destination.directory(), Path.of(item.originalPath()).getFileName().toString());
    }

    public synchronized void setTags(Entry entry, List<String> tags) throws IOException, SQLException {
        edit(rows -> {
            var row = requireActive(rows, entry);
            rows.put(row.id(), row.metadata(DocumentIdentity.tags(tags), row.position(), row.positionToResolve()));
        });
    }

    public synchronized List<String> changeTag(Entry entry, String tag, boolean add) throws IOException, SQLException {
        String label = tag.strip();
        var updated = new ArrayList<String>();
        edit(rows -> {
            var row = requireActive(rows, entry);
            updated.addAll(row.tags());
            if (add && updated.stream().noneMatch(label::equalsIgnoreCase)) updated.add(label);
            if (!add) updated.remove(label);
            rows.put(row.id(), row.metadata(DocumentIdentity.tags(updated), row.position(), row.positionToResolve()));
        });
        return DocumentIdentity.tags(updated);
    }

    synchronized ReadingProgress.State readingState(Entry entry) throws SQLException {
        if (readOnly) {
            return new ReadingProgress.State(entry.position(), entry.positionToResolve());
        }
        try (var connection = ArchiveCatalog.open(database, true)) {
            var row = ArchiveCatalog.find(connection, entry.id());
            if (row == null) row = TrashStore.find(connection, entry.id());
            return row == null || row.retired() ? new ReadingProgress.State(entry.position(), entry.positionToResolve())
                    : new ReadingProgress.State(row.position(), row.positionToResolve());
        }
    }

    synchronized void writeReadingPosition(Entry entry, String position) throws IOException, SQLException {
        writable();
        try (var connection = ArchiveCatalog.open(database, false)) {
            connection.setAutoCommit(false);
            var row = ArchiveCatalog.find(connection, entry.id());
            boolean deleted = row == null;
            if (deleted) row = TrashStore.find(connection, entry.id());
            if (row == null || !Objects.equals(row.digest(), entry.digest())) {
                throw staleEntry();
            }
            if (ReadingProgress.newer(ReadingProgress.decode(position), ReadingProgress.decode(row.position()))) {
                if (deleted) TrashStore.writePosition(connection, row, position);
                else ArchiveCatalog.writePosition(connection, entry.id(), position);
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

    ArchiveCatalog.Row requireActive(Map<String, ArchiveCatalog.Row> rows, Entry entry) throws IOException {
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
        return inventory(unused -> {}, () -> {});
    }

    private Inventory inventory(Consumer<String> progress, Runnable checkpoint) throws IOException {
        var folders = new ArrayList<Folder>();
        var entries = new ArrayList<Observed>();
        var rules = new HashMap<String, FolderRules.Effective>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                checkpoint.run();
                if (TrashStore.internal(root, directory)) return FileVisitResult.SKIP_SUBTREE;
                if (!directory.equals(root) && directory.getFileName().toString().startsWith(".archiver-delete-"))
                    return FileVisitResult.SKIP_SUBTREE;
                var local = FolderRules.read(directory);
                boolean isRoot = directory.equals(root);
                var name = directory.getFileName();
                var folder = new Folder(key(directory), isRoot ? null : key(directory.getParent()),
                        name == null ? directory.toString() : name.toString(), local);
                folders.add(folder);
                rules.put(folder.path(), local.applyTo(parentRules(rules, folder)));
                reportInventory(progress, folders, entries);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                checkpoint.run();
                var name = file.getFileName().toString();
                var folder = key(file.getParent());
                if (attributes.isRegularFile() && visibleFile(name, folder.isEmpty())) {
                    var extension = FolderRules.extension(name);
                    entries.add(new Observed(key(file), folder, name, extension,
                            rules.get(folder).allows(extension)));
                    if (entries.size() % 200 == 0) reportInventory(progress, folders, entries);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        reportInventory(progress, folders, entries);
        return new Inventory(folders, entries);
    }

    private static void reportInventory(Consumer<String> progress, List<Folder> folders, List<Observed> entries) {
        progress.accept("Verzeichnisse einlesen · " + folders.size() + " Ordner · " + entries.size() + " Dateien");
    }

    static boolean isCatalogFile(String name) {
        return DATABASE_FILES.contains(name.toLowerCase(java.util.Locale.ROOT));
    }

    private List<DocumentIdentity.Observation> observations(Inventory inventory, Consumer<String> progress, Runnable checkpoint)
            throws IOException {
        var observations = new ArrayList<DocumentIdentity.Observation>(inventory.entries().size());
        byte[] buffer = new byte[64 * 1024];
        for (var file : inventory.entries()) {
            checkpoint.run();
            if (observations.size() % 50 == 0) {
                progress.accept("Dateiinhalte prüfen · " + observations.size() + " / " + inventory.entries().size() + " Dateien");
            }
            var path = root.resolve(file.path());
            var first = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!first.isRegularFile() || !path.equals(path.toRealPath())) {
                throw new IOException("Datei wurde während des Einlesens geändert: " + file.path());
            }
            String digest;
            try {
                digest = DocumentIdentity.digest(path, checkpoint, buffer);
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
                           List<DocumentIdentity.Observation> observed, DocumentIdentity.Result result,
                           Consumer<String> progress)
            throws SQLException {
        var snapshot = snapshot(inventory, observed, result);
        List<Entry> deleted;
        List<TrashItem> trash;
        Set<String> mailAccountRoots;
        if (readOnly && Files.exists(database)) try (var db = ArchiveCatalog.open(database, true)) {
            deleted = TrashStore.files(db);
            trash = TrashStore.items(db);
            mailAccountRoots = ArchiveFiles.mailAccountRoots(db);
        } else {
            deleted = TrashStore.files(connection);
            trash = TrashStore.items(connection);
            mailAccountRoots = ArchiveFiles.mailAccountRoots(connection);
        }
        var indexed = new ArrayList<>(snapshot.entries());
        indexed.addAll(deleted);
        var statuses = DocumentIndex.refresh(connection, root, indexed, progress);
        var entries = snapshot.entries().stream().map(entry -> entry.indexed(statuses.get(entry.id()))).toList();
        return new Snapshot(snapshot.folders(), entries, snapshot.newViolations(), snapshot.pending(),
                ArchiveFiles.serverBoundPaths(connection), deleted.stream().map(entry -> entry.indexed(statuses.get(entry.id()))).toList(),
                trash, mailAccountRoots);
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
                    observed.get(i).digest(), "", ""));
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
