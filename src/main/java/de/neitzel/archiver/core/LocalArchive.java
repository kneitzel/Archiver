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

/** Owns a directory archive session and coordinates inventory, catalog, search, placement and trash operations. */
public final class LocalArchive implements AutoCloseable {
    /** Reserved filename used by local archive in the archive. */
    public static final String DATABASE_NAME = "archiver.sqlite";
    /** Disallowed format used by local archive. */
    public static final String DISALLOWED_FORMAT = "Format im Ordner nicht erlaubt";
    /** Database files used by local archive. */
    private static final Set<String> DATABASE_FILES = Set.of(
            DATABASE_NAME, DATABASE_NAME + "-journal", DATABASE_NAME + "-wal", DATABASE_NAME + "-shm");

    /** Root directory or model that bounds this operation. */
    @Getter private final Path root;
    /** Whether archive writes are disallowed. */
    @Getter private final boolean readOnly;
    /** SQLite catalog or index backing the operation. */
    private final Path database;
    /** Directory holding user-specific document positions. */
    private final Path readingProfile;
    /** Lookup of last read only entries maintained by local archive. */
    private Map<String, ArchiveCatalog.Row> lastReadOnlyEntries;
    /** SQLite connection for this catalog operation. */
    private Connection readOnlyIndex;
    /** Committed hits still eligible while populating a fresh read-only index. */
    private Set<String> readOnlyPending = Set.of();
    /** Cancellation signal checked immediately before committing scan writes. */
    private volatile boolean canceled;

    /** Stops future scan commits without blocking a window close. */
    public void cancelScan() { canceled = true; }

    /** Fails fast at transactional boundaries without waiting for priority readers. */
    void checkScan() {
        if (canceled) throw new java.util.concurrent.CancellationException();
    }

    /** Serializes inventories without preventing reads or short metadata changes. */
    private final Object scans = new Object();
    /** Foreground folder used only as a scheduling hint. */
    private volatile String visibleFolder = "";
    /** Last verified file attributes, used only for ordering. */
    private final Map<String, Fingerprint> hints = new HashMap<>();
    /** File metadata used to prioritize likely changes.
     * @param size byte length
     * @param time last modification
     * @param key file system identity
     */
    private record Fingerprint(long size, java.nio.file.attribute.FileTime time, Object key) {}

    /** Prefers this folder during the next scan phase.
     * @param path archive relative directory
     */
    public void preferFolder(String path) { visibleFolder = path; }

    /** Recovers incomplete operations before exposing the previous catalog.
     * @throws IOException on disk failure
     * @throws SQLException on journal failure
     */
    public synchronized void recover() throws IOException, SQLException { TrashStore.recover(this); }


    /**
     * Observed archive folder with its parent and effective local rules.
     *
     * @param path location of the file or archive entry
     * @param parent archive-relative path of the parent folder, or {@code null} for the archive root
     * @param name name used to register, select or present the item
     * @param rules configured placement or matching rules
     */
    public record Folder(String path, String parent, String name, FolderRules rules) {}

    /**
     * Directly observed files and subdirectories of one archive folder.
     *
     * @param folder archive folder record selected for browsing
     * @param directories child directories included in the inventory
     * @param files files affected by the current selection or scan
     */
    public record FolderListing(Folder folder, List<Folder> directories, List<Entry> files) {}

    /**
     * One catalogued document with identity, path, rule status, searchable metadata and reading position.
     *
     * @param path location of the file or archive entry
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @param extension filename extension used for format and policy checks
     * @param firstSeen time the archive first recorded the document
     * @param allowed whether the effective folder policy admits this file
     * @param id identifier used to look up the corresponding record
     * @param tags labels associated with the document
     * @param position reader location or index within the current sequence
     * @param positionToResolve saved position that must be reconciled with current content
     * @param digest content fingerprint used to match document versions
     * @param searchStatus outcome of extracting searchable content
     * @param subject subject extracted from the message headers
     * @param metadata extracted descriptive attributes for the document
     */
    public record Entry(String path, String folder, String name, String extension,
                        Instant firstSeen, boolean allowed, String id, List<String> tags,
                        String position, String positionToResolve, String digest, String searchStatus, String subject,
                        DocumentMetadata metadata) {
        /**
         * Initializes the entry for local archive with the supplied path.
         *
         * @param path location of the file or archive entry
         * @param folder folder within the current archive or mailbox scope
         * @param name name used to register, select or present the item
         * @param extension filename extension used for format and policy checks
         * @param firstSeen time the archive first recorded the document
         * @param allowed whether the effective folder policy admits this file
         * @param id identifier used to look up the corresponding record
         * @param tags labels associated with the document
         * @param position reader location or index within the current sequence
         * @param positionToResolve saved position that must be reconciled with current content
         * @param digest content fingerprint used to match document versions
         * @param searchStatus outcome of extracting searchable content
         * @param subject subject extracted from the message headers
         */
        public Entry(String path, String folder, String name, String extension, Instant firstSeen, boolean allowed,
                     String id, List<String> tags, String position, String positionToResolve, String digest,
                     String searchStatus, String subject) {
            this(path, folder, name, extension, firstSeen, allowed, id, tags, position, positionToResolve,
                    digest, searchStatus, subject, DocumentMetadata.EMPTY);
        }

        /**
         * Checks whether the entry still has a transient preview identity.
         *
         * @return true when this entry carries a temporary preview identifier
         */
        public boolean provisional() { return id.startsWith("preview:"); }

        /**
         * Returns the entry with its indexing outcome and extracted metadata.
         *
         * @param info cached metadata and extraction status
         * @return the entry with its indexing outcome and extracted metadata
         */
        Entry indexed(DocumentIndex.Info info) {
            return new Entry(path, folder, name, extension, firstSeen, allowed, id, tags, position,
                    positionToResolve, digest, info.status(), info.subject() == null ? "" : info.subject(),
                    info.metadata() == null ? DocumentMetadata.EMPTY : info.metadata());
        }

        /**
         * Creates an entry with the supplied labels while preserving its identity.
         *
         * @param updated new state to publish
         * @return an entry with the supplied labels while preserving its identity
         */
        public Entry withTags(List<String> updated) {
            return new Entry(path, folder, name, extension, firstSeen, allowed, id, List.copyOf(updated), position,
                    positionToResolve, digest, searchStatus, subject, metadata);
        }
    }

    /**
     * Unresolved former file identity retained with its labels and reader state.
     *
     * @param id identifier used to look up the corresponding record
     * @param formerPath last known path of the document before relocation
     * @param firstSeen time the archive first recorded the document
     * @param tags labels associated with the document
     * @param position reader location or index within the current sequence
     */
    public record Pending(String id, String formerPath, Instant firstSeen, List<String> tags, String position) {}

    /**
     * Retained item with its original location, recovery state and internal storage path.
     *
     * @param id identifier of the retained trash item
     * @param originalPath archive-relative location before deletion
     * @param storagePath path of the item under internal trash storage
     * @param deletedAt time at which the item moved into the trash
     * @param directory filesystem directory on which the operation acts
     * @param state state captured for subsequent processing
     * @param error diagnostic retained for presentation or retry
     */
    public record TrashItem(String id, String originalPath, String storagePath, Instant deletedAt,
                            boolean directory, String state, String error) {}

    /**
     * Checks whether the snapshot holds this identity in the trash.
     *
     * @param entry archive entry to inspect or modify
     * @return true for a retained trash entry
     */
    public static boolean isDeleted(Entry entry) { return entry != null && entry.path().startsWith(TrashStore.DIRECTORY + "/"); }
    /**
     * Resolves the pre-deletion path retained for a trashed entry.
     *
     * @param entry archive entry to inspect or modify
     * @return the pre-deletion path retained for a trashed entry
     */
    public static String originalPath(Entry entry) { return entry.folder().isEmpty() ? entry.name() : entry.folder() + "/" + entry.name(); }

    /**
     * Archive inventory exposed to the UI, including live and deleted entries, unresolved identities and protected paths.
     *
     * @param folders folder names or records in the current scope
     * @param entries document or message entries in the current scope
     * @param newViolations observations newly rejected by the active folder rules
     * @param pending operation or identity awaiting completion
     * @param serverBoundPaths paths protected by an active server association
     * @param deletedEntries catalog entries currently held in the trash
     * @param trashItems recoverable items retained in the archive trash
     * @param mailAccountRoots archive folders assigned to mail accounts
     */
    public record Snapshot(List<Folder> folders, List<Entry> entries, long newViolations,
                           List<Pending> pending, Set<String> serverBoundPaths,
                           List<Entry> deletedEntries, List<TrashItem> trashItems, Set<String> mailAccountRoots) {
        /**
         * Captures the snapshot state with a defensive copy of the supplied collection.
         *
         * @param folders folder names or records in the current scope
         * @param entries document or message entries in the current scope
         * @param newViolations observations newly rejected by the active folder rules
         * @param pending operation or identity awaiting completion
         * @param serverBoundPaths paths protected by an active server association
         * @param deletedEntries catalog entries currently held in the trash
         * @param trashItems recoverable items retained in the archive trash
         * @param mailAccountRoots archive folders assigned to mail accounts
         */
        public Snapshot {
            serverBoundPaths = Set.copyOf(serverBoundPaths);
            deletedEntries = List.copyOf(deletedEntries);
            trashItems = List.copyOf(trashItems);
            mailAccountRoots = Set.copyOf(mailAccountRoots);
        }
        /**
         * Initializes the snapshot for local archive with the supplied folders.
         *
         * @param folders folder names or records in the current scope
         * @param entries document or message entries in the current scope
         * @param newViolations observations newly rejected by the active folder rules
         * @param pending operation or identity awaiting completion
         * @param serverBoundPaths paths protected by an active server association
         * @param deletedEntries catalog entries currently held in the trash
         * @param trashItems recoverable items retained in the archive trash
         */
        public Snapshot(List<Folder> folders, List<Entry> entries, long newViolations, List<Pending> pending,
                        Set<String> serverBoundPaths, List<Entry> deletedEntries, List<TrashItem> trashItems) {
            this(folders, entries, newViolations, pending, serverBoundPaths, deletedEntries, trashItems, Set.of());
        }
        /**
         * Initializes the snapshot for local archive with the supplied folders.
         *
         * @param folders folder names or records in the current scope
         * @param entries document or message entries in the current scope
         * @param newViolations observations newly rejected by the active folder rules
         * @param pending operation or identity awaiting completion
         * @param serverBoundPaths paths protected by an active server association
         */
        public Snapshot(List<Folder> folders, List<Entry> entries, long newViolations, List<Pending> pending, Set<String> serverBoundPaths) {
            this(folders, entries, newViolations, pending, serverBoundPaths, List.of(), List.of());
        }
        /**
         * Initializes the snapshot for local archive with the supplied folders.
         *
         * @param folders folder names or records in the current scope
         * @param entries document or message entries in the current scope
         * @param newViolations observations newly rejected by the active folder rules
         * @param pending operation or identity awaiting completion
         */
        public Snapshot(List<Folder> folders, List<Entry> entries, long newViolations, List<Pending> pending) {
            this(folders, entries, newViolations, pending, Set.of());
        }
        /**
         * Tests whether the current snapshot permits this file or folder to move.
         *
         * @param path location of the file or archive entry
         * @return true when the file or folder may be relocated
         */
        public boolean canMove(String path) {
            return serverBoundPaths.stream().noneMatch(bound -> bound.equals(path) || bound.startsWith(path + "/"));
        }
    }

    /**
     * Counts of files and directories affected by a proposed folder-policy change.
     *
     * @param files files affected by the current selection or scan
     * @param folders number of directories affected by the scan or policy change
     */
    public record RuleImpact(long files, int folders) {}

    /**
     * Proposed destination, available name and policy feedback for an import draft.
     *
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @param freeName available filename after collision resolution
     * @param allowed whether the effective folder policy admits this file
     * @param message message being processed or text displayed to the user
     */
    public record ImportPreview(String folder, String name, String freeName, boolean allowed,
                                String message) {}

    /**
     * File location, extension and effective policy result before identity reconciliation.
     *
     * @param path location of the file or archive entry
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @param extension filename extension used for format and policy checks
     * @param allowed whether the effective folder policy admits this file
     * @param hint scheduling evidence from directory traversal
     */
    private record Observed(String path, String folder, String name, String extension, boolean allowed, Fingerprint hint) {}

    /**
     * Directories and file observations collected during an archive traversal.
     *
     * @param folders folder names or records in the current scope
     * @param entries document or message entries in the current scope
     */
    private record Inventory(List<Folder> folders, List<Observed> entries) {}

    /** Mutation of catalog rows applied as one archive edit. */
    @FunctionalInterface
    private interface CatalogEdit {
        /**
         * Applies a document metadata edit to the catalog rows within their transaction.
         *
         * @param rows rows in the order supplied by the caller
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        void apply(Map<String, ArchiveCatalog.Row> rows) throws IOException;
    }

    /**
     * Initializes the local archive with the supplied root.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param readOnly whether archive writes are disallowed
     * @throws IOException if the archive directory, catalog or trash recovery cannot be opened
     */
    public LocalArchive(Path root, boolean readOnly) throws IOException {
        this(root, readOnly, readingProfileDirectory());
    }

    /**
     * Starts a browsing session. The following refresh performs catalog recovery.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param readOnly whether archive writes are disallowed
     * @return open directory archive with its requested access mode
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public static LocalArchive openForBrowsing(Path root, boolean readOnly) throws IOException {
        return new LocalArchive(root, readOnly, readingProfileDirectory(), false);
    }

    /**
     * Locates the user-specific store for reader positions outside the archive.
     *
     * @return the user-specific store for reader positions outside the archive
     */
    private static Path readingProfileDirectory() {
        return de.neitzel.core.config.ApplicationDirectories.configurationDirectory("Archiver").resolve("reading");
    }

    /**
     * Initializes the local archive with the supplied root.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param readOnly whether archive writes are disallowed
     * @param readingProfile per-user directory for archive reader positions
     * @throws IOException if the archive directory, catalog or trash recovery cannot be opened
     */
    LocalArchive(Path root, boolean readOnly, Path readingProfile) throws IOException {
        this(root, readOnly, readingProfile, true);
    }

    /**
     * Initializes the local archive with the supplied root.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param readOnly whether archive writes are disallowed
     * @param readingProfile per-user directory for archive reader positions
     * @param recover whether to resume incomplete journaled work
     * @throws IOException if the archive directory, catalog or trash recovery cannot be opened
     */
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

    /**
     * Scans current files and reconciles their identities, metadata and search data.
     *
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public Snapshot refresh() throws IOException, SQLException {
        return refresh(false, unused -> {});
    }

    /**
     * Recreates derived search data from the current archive files.
     *
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public Snapshot rebuildSearchIndex() throws IOException, SQLException {
        return refresh(true, unused -> {});
    }

    /**
     * Scans current files and reconciles their identities, metadata and search data.
     *
     * @param rebuild whether to reconstruct derived data even for unchanged files
     * @param progress callback receiving synchronization or scan progress
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public Snapshot refresh(boolean rebuild, Consumer<String> progress) throws IOException, SQLException {
        return refresh(rebuild, progress, () -> {});
    }

    /**
     * Scans current files and reconciles their identities, metadata and search data.
     *
     * @param rebuild whether to reconstruct derived data even for unchanged files
     * @param progress callback receiving synchronization or scan progress
     * @param checkpoint cancellation and foreground priority check
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public Snapshot refresh(boolean rebuild, Consumer<String> progress, Runnable checkpoint)
            throws IOException, SQLException {
        return refresh(rebuild, progress, checkpoint, ignored -> {});
    }

    /** Publishes verified identities before starting text extraction.
     * @param rebuild force a full index replacement
     * @param progress phase notifications
     * @param checkpoint cancellation and priority boundary
     * @param verified receives the committed catalog
     * @return indexed inventory
     * @throws IOException on disk failure
     * @throws SQLException on catalog failure
     */
    public Snapshot refresh(boolean rebuild, Consumer<String> progress, Runnable checkpoint, Consumer<Snapshot> verified)
            throws IOException, SQLException {
        synchronized (scans) {
            checkpoint.run();
            checkScan();
            recover();
            var inventory = inventory(progress, checkpoint);
            var observed = observations(inventory, progress, checkpoint);
            checkpoint.run();
            var statuses = new HashMap<String, DocumentIndex.Info>();
            var snapshot = reconcileScan(rebuild, progress, inventory, observed, statuses);
            if (readOnly && Files.exists(database)) {
                var ids = new HashSet<String>();
                snapshot.entries().forEach(entry -> ids.add(entry.id()));
                snapshot.deletedEntries().forEach(entry -> ids.add(entry.id()));
                ids.removeAll(statuses.keySet());
                synchronized (this) { readOnlyPending = ids; }
            }
            checkpoint.run();
            verified.accept(snapshot);
            var indexed = new ArrayList<>(snapshot.entries());
            indexed.addAll(snapshot.deletedEntries());
            String preferred = visibleFolder;
            indexed.sort(java.util.Comparator.comparing(entry -> !entry.folder().equals(preferred)));
            try (var writer = readOnly ? null : ArchiveCatalog.open(database, false)) {
                DocumentIndex.refresh(readOnly ? readOnlyIndex : writer, root, indexed, statuses, progress, checkpoint, this);
            }
            checkpoint.run();
            if (readOnly) synchronized (this) { readOnlyPending = Set.of(); }
            return withIndex(snapshot, statuses);
        }
    }

    /** Reconciles identity and invalidates obsolete hits in one transaction.
     * @param rebuild replace all indexed passages
     * @param progress phase notifications
     * @param inventory current paths
     * @param observed verified files
     * @param statuses reusable fields
     * @return verified catalog
     * @throws IOException on disk failure
     * @throws SQLException on catalog failure
     */
    private synchronized Snapshot reconcileScan(boolean rebuild, Consumer<String> progress, Inventory inventory,
            List<DocumentIdentity.Observation> observed, Map<String, DocumentIndex.Info> statuses)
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
                snapshot = plan(readOnlyIndex, inventory, observed, result, statuses, rebuild);
                checkScan();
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
            var snapshot = plan(connection, inventory, observed, result, statuses, rebuild);
            progress.accept("Katalog und Ordneransicht speichern …");
            ArchiveCatalog.cacheFolders(connection, snapshot.folders());
            checkScan();
            connection.commit();
            return snapshot;
        }
    }

    /**
     * Lists one directory without reading document contents or locking the catalog.
     *
     * @param relative path relative to the archive root
     * @return the direct children of the requested archive folder
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public FolderListing readFolder(String relative) throws IOException {
        return readFolder(relative, unused -> {}, () -> {});
    }

    /** Publishes a bounded first page while continuing a large directory listing.
     * @param relative folder path
     * @param firstPage receives up to 100 initial items when the listing is large
     * @param checkpoint checks cancellation without waiting on foreground readers
     * @return all children
     * @throws IOException on invalid paths or inaccessible folders
     */
    public FolderListing readFolder(String relative, Consumer<FolderListing> firstPage, Runnable checkpoint) throws IOException {
        var destination = Placement.destination(root, relative, false);
        var directory = destination.directory();
        boolean atRoot = directory.equals(root);
        String folderPath = key(directory);
        var local = new Folder(folderPath, atRoot ? null : key(directory.getParent()),
                atRoot ? rootName() : directory.getFileName().toString(), FolderRules.read(directory));
        var children = new ArrayList<Folder>();
        var files = new ArrayList<Entry>();
        var unknown = new FolderRules(false, "", FolderRules.Base.INHERIT, Set.of(), Set.of());
        boolean published = false;
        try (var listing = Files.newDirectoryStream(directory)) {
            for (var path : listing) {
                checkpoint.run();
                if (!published && children.size() + files.size() >= 100) {
                    published = true;
                    firstPage.accept(new FolderListing(local, List.copyOf(children), List.copyOf(files)));
                }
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

    /**
     * Determines whether an observed file belongs in the visible archive inventory.
     *
     * @param name name used to register, select or present the item
     * @param atRoot whether the file is an immediate child of the archive root
     * @return true when the entry belongs in the visible inventory
     */
    private static boolean visibleFile(String name, boolean atRoot) {
        return !name.equals(FolderRules.FILE_NAME) && !name.startsWith(".archiver-import-")
                && !name.startsWith(".archiver-rules-") && !name.startsWith(".archiver-delete-")
                && !(atRoot && isCatalogFile(name));
    }

    /**
     * Reconstructs the initial view from the existing catalog before scanning.
     *
     * @return matching entry when present
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Optional<Snapshot> cachedSnapshot() throws SQLException {
        if (Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try (var connection = ArchiveCatalog.open(database, true)) {
            connection.setAutoCommit(false);
            return Optional.of(cachedSnapshot(connection));
        }
    }

    /**
     * Reconstructs the initial view from the existing catalog before scanning.
     *
     * @param connection open connection used by the operation
     * @return refreshed inventory reflecting the completed archive operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Adds a parent directory implied by a stored archive path.
     *
     * @param folders folder records indexed by their archive-relative path
     * @param path location of the file or archive entry
     */
    private void addInferredFolder(Map<String, Folder> folders, String path) {
        if (folders.containsKey(path)) return;
        int slash = path.lastIndexOf('/');
        String parent = path.isEmpty() ? null : slash < 0 ? "" : path.substring(0, slash);
        if (parent != null) addInferredFolder(folders, parent);
        String name = path.isEmpty() ? rootName() : path.substring(slash + 1);
        folders.put(path, new Folder(path, parent, name,
                new FolderRules(false, "", FolderRules.Base.INHERIT, Set.of(), Set.of())));
    }

    /**
     * Formats the archive root name for folder listings.
     *
     * @return the archive root name for folder listings
     */
    private String rootName() {
        return Objects.toString(root.getFileName(), root.toString());
    }

    /**
     * Queries the document index for passages matching the supplied text.
     *
     * @param query search expression or prepared query
     * @return the resulting entries keyed for lookup
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public Map<String, SearchResult> search(String query) throws SQLException {
        return search(query, false);
    }

    /**
     * Queries the document index for passages matching the supplied text.
     *
     * @param query search expression or prepared query
     * @param includeDeleted whether the search includes recoverable deleted documents
     * @return the resulting entries keyed for lookup
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public Map<String, SearchResult> search(String query, boolean includeDeleted) throws SQLException {
        if (readOnly) synchronized (this) {
            if (readOnlyIndex == null) return searchCatalog(query, includeDeleted);
            var found = new HashMap<>(DocumentIndex.search(readOnlyIndex, query));
            if (!readOnlyPending.isEmpty()) {
                searchCatalog(query, includeDeleted).forEach((id, result) -> {
                    if (readOnlyPending.contains(id)) found.putIfAbsent(id, result);
                });
            }
            if (Files.exists(database)) try (var db = ArchiveCatalog.open(database, true)) {
                TrashStore.filterSearch(db, found, includeDeleted);
            }
            return Map.copyOf(found);
        }
        return searchCatalog(query, includeDeleted);
    }

    /** Removes replaced passages from the read-only fallback.
     * @param ids newly indexed document identifiers
     */
    void published(Set<String> ids) {
        if (!readOnlyPending.isEmpty()) readOnlyPending.removeAll(ids);
    }

    /** Reads one consistent committed version over a separate connection.
     * @param query requested text
     * @param includeDeleted include trash
     * @return matching entries
     * @throws SQLException on database failure
     */
    private Map<String, SearchResult> searchCatalog(String query, boolean includeDeleted) throws SQLException {
        if (Files.notExists(database)) return Map.of();
        try (var connection = ArchiveCatalog.open(database, true)) {
            connection.setAutoCommit(false);
            if (!ArchiveCatalog.hasTable(connection, "document_text")) return Map.of();
            var found = new HashMap<>(DocumentIndex.search(connection, query));
            TrashStore.filterSearch(connection, found, includeDeleted);
            return Map.copyOf(found);
        }
    }

    /** {@inheritDoc} */
    @Override public void close() throws SQLException {
        cancelScan();
        synchronized (scans) {
            synchronized (this) {
                if (readOnlyIndex != null) {
                    readOnlyIndex.close();
                    readOnlyIndex = null;
                }
            }
        }
    }

    /** Reads a viewer preference during background preparation.
     * @param entry document whose bytes were verified
     * @param kind viewer identifier
     * @return scale for a single tab
     */
    public ViewScale scale(Entry entry, String kind) {
        String storedId = entry.firstSeen() == null ? null : entry.id();
        if (entry.provisional() && entry.digest() != null) storedId = previewScaleId(entry);
        return new ViewScale(readingProfile, root, entry, kind, storedId);
    }

    /** Resolves a preference before the full catalog arrives without enabling preview writes.
     * @param entry live file whose digest has been checked
     * @return current catalog identity for these bytes or null if unavailable
     */
    private String previewScaleId(Entry entry) {
        if (!Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var connection = ArchiveCatalog.open(database, true)) {
            for (var row : ArchiveCatalog.entriesAt(connection, List.of(entry.path())).values()) {
                if (!row.retired() && row.path().equals(entry.path()) && entry.digest().equals(row.digest()))
                    return row.id();
            }
        } catch (SQLException unavailable) {
            System.getLogger(LocalArchive.class.getName()).log(System.Logger.Level.DEBUG,
                    "Zoom für Vorschau nicht verfügbar", unavailable);
        }
        return null;
    }

    /**
     * Opens the reader position store for the active archive and profile.
     *
     * @param entry archive entry to inspect or modify
     * @return position store scoped to this archive, entry and user profile
     */
    public ReadingProgress readingProgress(Entry entry) {
        return new ReadingProgress(this, entry, readingProfile);
    }

    /**
     * Combines per-user reading positions with those stored in the writable catalog.
     *
     * @param inventory observed archive or remote object collection
     * @param observed file or folder observations from the current inventory
     * @param result completed operation or search result to process
     */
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

    /** Captures preview identity before reading content.
     * @param entry a listing or cached row
     * @return row with a verified digest
     * @throws IOException for missing or changed files
     */
    public Entry preview(Entry entry) throws IOException {
        var path = documentPath(entry);
        if (entry.digest() != null) return entry;
        return new Entry(entry.path(), entry.folder(), entry.name(), entry.extension(), entry.firstSeen(), entry.allowed(),
                "preview:" + entry.path(), List.of(), null, null, DocumentIdentity.digest(path), "", "");
    }

    /**
     * Resolves an active entry to its current physical document path.
     *
     * @param entry archive entry to inspect or modify
     * @return location of the file or archive entry
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public Path documentPath(Entry entry) throws IOException {
        Path path = root.resolve(entry.path()).normalize();
        if (!path.startsWith(root) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !path.equals(path.toRealPath())
                || (entry.digest() != null && !entry.digest().equals(DocumentIdentity.digest(path)))) {
            throw staleEntry();
        }
        return path;
    }

    /**
     * Reads the grid presentation profiles saved with this archive.
     *
     * @return the grid presentation profiles saved with this archive
     * @throws IOException if stored folder presentation profiles cannot be read
     */
    public JsonObject displayProfiles() throws IOException {
        if (Files.notExists(database, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var db = ArchiveCatalog.open(database, true)) {
            return ArchiveCatalog.displayProfiles(db);
        } catch (SQLException | RuntimeException failure) {
            throw new IOException("Anzeigeprofile konnten nicht gelesen werden.", failure);
        }
    }

    /**
     * Applies changes to the grid profiles stored with the archive.
     *
     * @param edit change to apply to the document or settings
     * @throws IOException if the active archive cannot persist the new presentation profiles
     */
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

    /**
     * Resolves the registered directory for the selected mail account.
     *
     * @param relative path relative to the archive root
     * @return target location for the file or operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public Path mailAccountPath(String relative) throws IOException {
        writable();
        var destination = root;
        for (String part : relative.strip().split("/", -1)) {
            destination = Placement.file(root, destination, part);
        }
        return destination;
    }

    /** Registers a local mail root with the enclosing archive catalog. */
    @FunctionalInterface
    public interface MailFolderRegistration {
        /**
         * Commits updated catalog information and returns the resulting archive state.
         *
         * @throws SQLException if the archive catalog cannot execute the database operation
         */
        void commit() throws SQLException;
    }

    /**
     * Registers the selected archive folder as an account root.
     *
     * @param path location of the file or archive entry
     * @param registration callback that registers a local account folder
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Validates the proposed location against mail folder restrictions.
     *
     * @param path location of the file or archive entry
     * @throws IOException if the requested destination is outside the configured mail subtree
     */
    public void checkMailPlacement(Path path) throws IOException {
        writable();
        var destination = mailDirectory(path);
        if (!destination.formats().mail()) {
            throw new IOException("Der Zielordner gehört zu keinem Mail-Teilbaum.");
        }
        requireAllowed(destination, "eml");
    }

    /**
     * Checks that the proposed account root is valid for this archive.
     *
     * @param path location of the file or archive entry
     * @throws IOException if the account folder is no longer configured as a mail subtree
     */
    public void checkMailAccount(Path path) throws IOException {
        writable();
        if (!FolderRules.read(mailDirectory(path).directory()).mail()) {
            throw new IOException("Der Kontoordner ist nicht mehr als Mail-Teilbaum konfiguriert.");
        }
    }

    /**
     * Resolves a local mail directory and checks its location within the archive.
     *
     * @param path location of the file or archive entry
     * @return validated target folder and its effective placement rules
     * @throws IOException if the requested account directory is not a valid child of the archive
     */
    private Placement.Destination mailDirectory(Path path) throws IOException {
        var directory = path.toAbsolutePath().normalize();
        if (!directory.startsWith(root) || directory.equals(root)) {
            throw new IOException("Mailkonten benötigen einen eigenen Unterordner im Archiv.");
        }
        return Placement.destination(root, key(directory), false);
    }

    /**
     * Reads import name and destination patterns for this archive.
     *
     * @param folder archive folder record selected for browsing
     * @return editable representation of the active archive naming rules
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public synchronized String namingRules(Folder folder) throws IOException {
        return NamingRules.readEditor(Placement.destination(root, folder.path(), false).directory());
    }

    /**
     * Validates and writes the archive's import naming rules.
     *
     * @param folder archive folder record selected for browsing
     * @param previous prior saved naming-rule text used for conflict detection
     * @param text text to parse, index or display
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public synchronized void saveNamingRules(Folder folder, String previous, String text) throws IOException {
        writable();
        var directory = Placement.destination(root, folder.path(), false).directory();
        if (!NamingRules.readEditor(directory).equals(previous)) {
            throw changedRules();
        }
        NamingRules.writeEditor(directory, text);
    }

    /**
     * Computes the proposed destination, available name and rule feedback before copying.
     *
     * @param source filesystem path supplying the document to process
     * @param selectedFolder archive-relative destination currently selected by the user
     * @param followFolderRule whether to apply the destination from the matching filename rule
     * @param manualName filename explicitly entered in the placement draft
     * @return suggested location, available filename and validation feedback
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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

    /**
     * Copies the selected source into the archive and assigns its initial tags.
     *
     * @param source filesystem path supplying the document to process
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @param tags labels associated with the document
     * @throws IOException if placement is not permitted, the source is invalid or publishing the copy fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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
                    DocumentIndex.indexNew(connection, root, List.of(new Entry(entry.path(), folder, name,
                            FolderRules.extension(name), entry.firstSeen(), true, entry.id(), entry.tags(), null, null,
                            digest, "", "")));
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

    /**
     * Moves an archive entry to the selected folder and filename.
     *
     * @param entry archive entry to inspect or modify
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void move(Entry entry, String folder, String name) throws IOException, SQLException {
        writable();
        TrashStore.recover(this);
        requireSameExtension(entry.name(), name);
        ArchiveFiles.move(this, List.of(entry.path()), folder, Map.of(entry.path(), name), entry);
    }

    /**
     * Moves complete selections and updates identities and full-text data in the same transaction.
     *
     * @param paths paths involved in the operation
     * @param folder folder within the current archive or mailbox scope
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Snapshot movePaths(List<String> paths, String folder) throws IOException, SQLException {
        writable();
        TrashStore.recover(this);
        return ArchiveFiles.move(this, paths, folder, Map.of(), null);
    }

    /**
     * Moves local files/folders to the recoverable archive trash.
     *
     * @param paths paths involved in the operation
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Snapshot deletePaths(List<String> paths) throws IOException, SQLException {
        writable();
        return ArchiveFiles.delete(this, paths);
    }

    /**
     * Restores the selected trash items to available paths in the archive.
     *
     * @param id identifier of the retained trash item
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Snapshot restoreTrash(String id, String folder, String name) throws IOException, SQLException {
        writable();
        return TrashStore.restore(this, id, folder, name);
    }

    /**
     * Permanently purges all retained trash entries.
     *
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Snapshot emptyTrash() throws IOException, SQLException {
        writable();
        return TrashStore.empty(this);
    }

    /**
     * Permanently removes the selected trash items and their derived data.
     *
     * @param ids identifiers included in this operation
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Snapshot purgeTrash(List<String> ids) throws IOException, SQLException {
        writable();
        return TrashStore.purge(this, ids);
    }

    /**
     * Finds an unused filename for restoring the item into the selected archive folder.
     *
     * @param item entry targeted by the operation
     * @param folder folder within the current archive or mailbox scope
     * @return unused restore filename within the selected folder
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    public synchronized String availableRestoreName(TrashItem item, String folder) throws IOException {
        var destination = Placement.destination(root, folder, false);
        return Placement.availableName(destination.directory(), Path.of(item.originalPath()).getFileName().toString());
    }

    /**
     * Replaces the labels assigned to the selected document identity.
     *
     * @param entry archive entry to inspect or modify
     * @param tags labels associated with the document
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void setTags(Entry entry, List<String> tags) throws IOException, SQLException {
        edit(rows -> {
            var row = requireActive(rows, entry);
            rows.put(row.id(), row.metadata(DocumentIdentity.tags(tags), row.position(), row.positionToResolve()));
        });
    }

    /**
     * Applies an add or remove operation to the selected document's tags.
     *
     * @param entry archive entry to inspect or modify
     * @param tag label to assign, find or remove
     * @param add whether to add the tag instead of removing it
     * @return ordered results
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Resolves the saved reader position and any candidate requiring reconciliation.
     *
     * @param entry archive entry to inspect or modify
     * @return saved reader position and any unresolved candidate
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Persists a reader position in the writable archive catalog.
     *
     * @param entry archive entry to inspect or modify
     * @param position reader location or index within the current sequence
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Stores the current reader position using the archive's active write mode.
     *
     * @param entry archive entry to inspect or modify
     * @param position reader location or index within the current sequence
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void saveReadingPosition(Entry entry, String position) throws IOException, SQLException {
        edit(rows -> {
            var row = requireActive(rows, entry);
            rows.put(row.id(), row.metadata(row.tags(), position, null));
        });
    }

    /**
     * Transfers retained document metadata to the selected current observation.
     *
     * @param from former document identity whose retained metadata will be assigned
     * @param to active document entry considered for the assignment
     * @param tags labels associated with the document
     * @param position reader location or index within the current sequence
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Discards the unresolved former identity selected by the caller.
     *
     * @param pending operation or identity awaiting completion
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void discard(Pending pending) throws IOException, SQLException {
        edit(rows -> rows.remove(requirePending(rows, pending).id()));
    }

    /**
     * Applies the catalog edit and republishes the affected archive state.
     *
     * @param edit change to apply to the document or settings
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Rejects operations on an entry that is no longer active.
     *
     * @param rows rows in the order supplied by the caller
     * @param entry archive entry to inspect or modify
     * @return row selected for display or persistence
     * @throws IOException if the expected identity is no longer active
     */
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

    /**
     * Finds the current catalog entry for the supplied archive path.
     *
     * @param rows rows in the order supplied by the caller
     * @param path location of the file or archive entry
     * @return the current catalog entry for the supplied archive path
     */
    private static ArchiveCatalog.Row activeAt(Map<String, ArchiveCatalog.Row> rows, String path) {
        return rows.values().stream().filter(row -> !row.retired() && row.path().equals(path))
                .findFirst().orElse(null);
    }

    /**
     * Requires a still-unresolved former document identity.
     *
     * @param rows rows in the order supplied by the caller
     * @param pending operation or identity awaiting completion
     * @return row selected for display or persistence
     * @throws IOException if the identity no longer awaits assignment
     */
    private static ArchiveCatalog.Row requirePending(Map<String, ArchiveCatalog.Row> rows, Pending pending)
            throws IOException {
        var row = rows.get(pending.id());
        if (row == null || !row.retired()) {
            throw staleEntry();
        }
        return row;
    }

    /**
     * Reports that the selected entry no longer matches the current inventory.
     *
     * @return exception explaining that the selected entry is stale
     */
    private static IOException staleEntry() {
        return new IOException("Der Archiveintrag hat sich geändert. Bitte das Archiv neu einlesen.");
    }

    /**
     * Checks that the proposed name preserves the document type.
     *
     * @param original original filename or entry before transformation
     * @param name name used to register, select or present the item
     * @throws IOException if renaming the document would change its extension
     */
    private static void requireSameExtension(String original, String name) throws IOException {
        if (!FolderRules.extension(original).equals(FolderRules.extension(name))) {
            throw new IOException("Die Dateiendung muss erhalten bleiben.");
        }
    }

    /**
     * Rejects a destination prohibited by effective folder rules.
     *
     * @param destination target location for the file or operation
     * @param extension filename extension used for format and policy checks
     * @throws IOException if the effective folder policy rejects the document extension
     */
    private static void requireAllowed(Placement.Destination destination, String extension) throws IOException {
        if (!destination.formats().allows(extension)) {
            throw new IOException(DISALLOWED_FORMAT + ": " + destination.directory());
        }
    }

    /**
     * Rejects the destination if the proposed path is already occupied.
     *
     * @param target filesystem destination of the operation
     * @throws FileAlreadyExistsException if file already exists prevents the operation from completing
     */
    private static void checkFree(Path target) throws FileAlreadyExistsException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(target.toString(), null, "Der Dateiname ist bereits belegt.");
        }
    }

    /**
     * Publishes the prepared file at the validated destination.
     *
     * @param source filesystem path supplying the document to process
     * @param target filesystem destination of the operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void publish(Path source, Path target) throws IOException {
        try {
            Files.createLink(target, source);
        } catch (FileAlreadyExistsException e) {
            throw e;
        } catch (UnsupportedOperationException | FileSystemException e) {
            Files.copy(source, target);
        }
    }

    /**
     * Rolls back a newly published file after a failed catalog mutation.
     *
     * @param target filesystem destination of the operation
     * @param digest content fingerprint used to match document versions
     * @param error diagnostic retained for presentation or retry
     */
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

    /**
     * Rejects changes when the archive is open in read-only mode.
     *
     * @throws IOException if the archive was opened in read-only mode
     */
    private void writable() throws IOException {
        if (readOnly) {
            throw new IOException("Das Archiv ist schreibgeschützt.");
        }
    }

    /**
     * Counts the files and folders affected by proposed rule changes.
     *
     * @param folder archive folder record selected for browsing
     * @param replacement value that should take the place of the prior entry
     * @return file and folder counts affected by the proposed change
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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

    /**
     * Persists the selected folder rules and updates affected inventory data.
     *
     * @param folder archive folder record selected for browsing
     * @param replacement value that should take the place of the prior entry
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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

    /**
     * Walks the local archive and collects folder and file observations.
     *
     * @return entries observed in the requested scope
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private Inventory inventory() throws IOException {
        return inventory(unused -> {}, () -> {});
    }

    /**
     * Walks the local archive and collects folder and file observations.
     *
     * @param progress callback receiving synchronization or scan progress
     * @param checkpoint cancellation and foreground priority check
     * @return entries observed in the requested scope
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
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
                            rules.get(folder).allows(extension), new Fingerprint(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey())));
                    if (entries.size() % 200 == 0) reportInventory(progress, folders, entries);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        reportInventory(progress, folders, entries);
        return new Inventory(folders, entries);
    }

    /**
     * Reports progress while enumerating archive folders and entries.
     *
     * @param progress callback receiving synchronization or scan progress
     * @param folders callback receiving the folders discovered by the scan
     * @param entries document or message entries in the current scope
     */
    private static void reportInventory(Consumer<String> progress, List<Folder> folders, List<Observed> entries) {
        progress.accept("Verzeichnisse einlesen · " + folders.size() + " Ordner · " + entries.size() + " Dateien");
    }

    /**
     * Recognizes internal catalog files that must be excluded from archive contents.
     *
     * @param name name used to register, select or present the item
     * @return true for a reserved archive database file
     */
    static boolean isCatalogFile(String name) {
        return DATABASE_FILES.contains(name.toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * Collects identity observations from the current file inventory.
     *
     * @param inventory observed archive or remote object collection
     * @param progress callback receiving synchronization or scan progress
     * @param checkpoint cancellation and foreground priority check
     * @return current filesystem paths, digests and policy results
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private List<DocumentIdentity.Observation> observations(Inventory inventory, Consumer<String> progress, Runnable checkpoint)
            throws IOException {
        var observations = new ArrayList<DocumentIdentity.Observation>(inventory.entries().size());
        byte[] buffer = new byte[64 * 1024];
        var preferred = visibleFolder;
        var ordered = new ArrayList<>(inventory.entries());
        ordered.sort(java.util.Comparator.comparing((Observed file) -> !file.folder().equals(preferred))
                .thenComparing(file -> file.hint().equals(hints.get(file.path()))));
        var verified = new HashMap<String, DocumentIdentity.Observation>();
        long bytes = 0;
        for (var file : ordered) {
            checkpoint.run();
            if (verified.size() % 50 == 0) {
                progress.accept("Dateiinhalte prüfen · " + verified.size() + " / " + inventory.entries().size() + " Dateien");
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
            verified.put(file.path(), new DocumentIdentity.Observation(file.path(), digest, file.allowed()));
            if (digest != null) bytes += last.size();
            hints.put(file.path(), file.hint());
        }
        progress.accept("Dateiinhalte geprüft · " + verified.size() + " Dateien · " + bytes + " Bytes");
        hints.keySet().retainAll(verified.keySet());
        for (var file : inventory.entries()) {
            observations.add(verified.get(file.path()));
        }
        return observations;
    }

    /**
     * Refreshes the derived document search data for an inventory.
     *
     * @param connection open connection used by the operation
     * @param inventory observed archive or remote object collection
     * @param observed file or folder observations from the current inventory
     * @param result completed operation or search result to process
     * @param progress progress updates retained for the current mail operation
     * @return refreshed inventory reflecting the completed archive operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private Snapshot plan(Connection connection, Inventory inventory,
                           List<DocumentIdentity.Observation> observed, DocumentIdentity.Result result,
                           Map<String, DocumentIndex.Info> statuses, boolean rebuild)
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
        statuses.putAll(DocumentIndex.plan(connection, indexed, rebuild));
        return withIndex(new Snapshot(snapshot.folders(), snapshot.entries(), snapshot.newViolations(), snapshot.pending(),
                ArchiveFiles.serverBoundPaths(connection), deleted, trash, mailAccountRoots), statuses);
    }

    /** Combines metadata with the committed catalog.
     * @param snapshot verified entries
     * @param statuses reusable or newly extracted fields
     * @return enriched view
     */
    private static Snapshot withIndex(Snapshot snapshot, Map<String, DocumentIndex.Info> statuses) {
        java.util.function.Function<Entry, Entry> enrich = entry -> entry.indexed(statuses.getOrDefault(entry.id(),
                new DocumentIndex.Info("Indizierung ausstehend", "", DocumentMetadata.EMPTY)));
        return new Snapshot(snapshot.folders(), snapshot.entries().stream().map(enrich).toList(), snapshot.newViolations(),
                snapshot.pending(), snapshot.serverBoundPaths(), snapshot.deletedEntries().stream().map(enrich).toList(),
                snapshot.trashItems(), snapshot.mailAccountRoots());
    }

    /**
     * Builds the archive snapshot consumed by folder, search and trash views.
     *
     * @param inventory observed archive or remote object collection
     * @param observed file or folder observations from the current inventory
     * @param result completed operation or search result to process
     * @return refreshed inventory reflecting the completed archive operation
     */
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

    /**
     * Obtains the stored reader anchor awaiting identity reconciliation.
     *
     * @param row row selected for display or persistence
     * @return the stored reader anchor awaiting identity reconciliation
     */
    private static String pendingPosition(ArchiveCatalog.Row row) {
        return row.position() == null ? row.positionToResolve() : row.position();
    }

    /**
     * Converts a path into the portable key relative to this archive.
     *
     * @param path location of the file or archive entry
     * @return stable lookup key used by the archive
     */
    private String key(Path path) {
        return StreamSupport.stream(root.relativize(path).spliterator(), false)
                .map(Path::toString)
                .collect(Collectors.joining("/"));
    }

    /**
     * Resolves the effective rules inherited from the containing folder.
     *
     * @param rules configured placement or matching rules
     * @param folder archive folder record selected for browsing
     * @return the effective rules inherited from the containing folder
     */
    private static FolderRules.Effective parentRules(Map<String, FolderRules.Effective> rules, Folder folder) {
        return folder.parent() == null ? FolderRules.Effective.ROOT : rules.get(folder.parent());
    }

    /**
     * Checks that the selected folder still exists in this archive.
     *
     * @param inventory observed archive or remote object collection
     * @param folder archive folder record selected for browsing
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void requireCurrentFolder(Inventory inventory, Folder folder) throws IOException {
        if (inventory.folders().stream().noneMatch(candidate -> candidate.path().equals(folder.path())
                && Objects.equals(candidate.rules(), folder.rules()))) {
            throw changedRules();
        }
    }

    /**
     * Creates the error returned when folder rules have changed since the last read.
     *
     * @return exception explaining that the folder rules have changed
     */
    private static IOException changedRules() {
        return new IOException("Die Ordnerregeln wurden inzwischen geändert. Bitte das Archiv neu einlesen.");
    }
}
