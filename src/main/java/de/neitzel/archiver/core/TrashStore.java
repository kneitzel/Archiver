package de.neitzel.archiver.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Persistent trash metadata and a redo journal spanning SQLite and filesystem renames. */
final class TrashStore {
    /** Directory used by trash store. */
    static final String DIRECTORY = ".Trash";
    /** JSON codec used for the persisted or exchanged archive data. */
    private static final Gson JSON = new GsonBuilder().registerTypeAdapter(Instant.class, new TypeAdapter<Instant>() {
        @Override public void write(com.google.gson.stream.JsonWriter out, Instant value) throws IOException { out.value(value.toString()); }
        @Override public Instant read(com.google.gson.stream.JsonReader in) throws IOException { return Instant.parse(in.nextString()); }
    }.nullSafe()).create();
    /** Identifier used to recognize trash store data. */
    private static final String MARKER = "Archiver Trash 1\n";
    /**
     * Source, destination and folder information needed to replay a trash operation.
     *
     * @param item entry targeted by the operation
     * @param source serialized source identifier or input text
     * @param target destination of the requested operation
     * @param folders folder names or records in the current scope
     */
    record Plan(String item, String source, String target, List<LocalArchive.Folder> folders) {}
    /**
     * Journaled trash action with its ordered filesystem and catalog changes.
     *
     * @param id identifier of the retained trash item
     * @param action type of the journal entry ({@code TRASH}, {@code RESTORE}, or {@code PURGE})
     * @param plans ordered changes in a journaled operation
     */
    record Operation(String id, String action, List<Plan> plans) {}

    /**
     * Recognizes the application-owned trash storage path.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param path location of the file or archive entry
     * @return true for a path belonging to internal trash storage
     */
    static boolean internal(Path root, Path path) {
        Path relative = root.relativize(path);
        return relative.getNameCount() > 0 && relative.getName(0).toString().equalsIgnoreCase(DIRECTORY);
    }

    /**
     * Creates the SQLite trash tables and recovery journal.
     *
     * @param db database connection or fixture catalog
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void create(Connection db) throws SQLException {
        try (var sql = db.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS trash_items(id TEXT PRIMARY KEY, original_path TEXT NOT NULL,
                    storage_path TEXT NOT NULL, deleted_at TEXT NOT NULL, directory INTEGER NOT NULL,
                    state TEXT NOT NULL, error TEXT NOT NULL DEFAULT '', folders TEXT NOT NULL)
                    """);
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS trash_entries(id TEXT PRIMARY KEY, trash_id TEXT NOT NULL,
                    original_path TEXT NOT NULL, retired INTEGER NOT NULL, metadata TEXT NOT NULL)
                    """);
            sql.execute("CREATE INDEX IF NOT EXISTS trash_entries_item ON trash_entries(trash_id)");
            sql.execute("CREATE TABLE IF NOT EXISTS trash_operations(id TEXT PRIMARY KEY, payload TEXT NOT NULL)");
        }
    }

    /**
     * Loads the recoverable trash inventory from the archive catalog.
     *
     * @param db database connection or fixture catalog
     * @return the recoverable trash inventory from the archive catalog
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static List<LocalArchive.TrashItem> items(Connection db) throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "trash_items")) return List.of();
        var result = new ArrayList<LocalArchive.TrashItem>();
        try (var sql = db.createStatement(); var rows = sql.executeQuery("""
                SELECT id,original_path,storage_path,deleted_at,directory,state,error FROM trash_items
                WHERE state<>'PREPARED' ORDER BY deleted_at DESC,id
                """)) {
            while (rows.next()) result.add(new LocalArchive.TrashItem(rows.getString(1), rows.getString(2),
                    rows.getString(3), Instant.parse(rows.getString(4)), rows.getBoolean(5), rows.getString(6), rows.getString(7)));
        }
        return List.copyOf(result);
    }

    /**
     * Loads the files belonging to a selected trash item.
     *
     * @param db database connection or fixture catalog
     * @return ordered results
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static List<LocalArchive.Entry> files(Connection db) throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "trash_items")) return List.of();
        var result = new ArrayList<LocalArchive.Entry>();
        var columns = DocumentIndex.indexColumns(db);
        var subject = columns.contains("subject") ? "d.subject" : "NULL";
        var metadata = columns.contains("metadata") ? "d.metadata" : "NULL";
        try (var sql = db.createStatement(); var rows = sql.executeQuery("""
                SELECT e.metadata,t.original_path,t.storage_path,d.status,%s,%s
                FROM trash_entries e JOIN trash_items t ON t.id=e.trash_id
                LEFT JOIN indexed_documents d ON d.id=e.id
                WHERE t.state='TRASHED' AND e.retired=0 ORDER BY e.original_path
                """.formatted(subject, metadata))) {
            while (rows.next()) {
                var row = JSON.fromJson(rows.getString(1), ArchiveCatalog.Row.class);
                String physical = rows.getString(3) + row.path().substring(rows.getString(2).length());
                var entry = entry(row, physical);
                result.add(rows.getString(4) == null ? entry : entry.indexed(new DocumentIndex.Info(
                        rows.getString(4), rows.getString(5), DocumentIndex.decode(rows.getString(6)))));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Looks up a retained entry in the trash schema when the schema is available.
     *
     * @param db database connection or fixture catalog
     * @param id identifier of the retained trash item
     * @return row containing the resolved archive metadata
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static ArchiveCatalog.Row find(Connection db, String id) throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "trash_entries")) return null;
        try (var query = db.prepareStatement("SELECT metadata FROM trash_entries WHERE id=?")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) { return row.next() ? JSON.fromJson(row.getString(1), ArchiveCatalog.Row.class) : null; }
        }
    }

    /**
     * Filters trash-backed search hits according to the current query scope.
     *
     * @param db database connection or fixture catalog
     * @param found matches accumulated so far
     * @param includeDeleted whether the search includes recoverable deleted documents
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void filterSearch(Connection db, Map<String, SearchResult> found, boolean includeDeleted) throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "trash_entries")) return;
        try (var sql = db.createStatement(); var rows = sql.executeQuery("""
                SELECT e.id,t.state,e.retired FROM trash_entries e JOIN trash_items t ON t.id=e.trash_id
                """)) {
            while (rows.next()) if (!includeDeleted || !rows.getString(2).equals("TRASHED") || rows.getBoolean(3))
                found.remove(rows.getString(1));
        }
    }

    /**
     * Persists the reader anchor associated with a document identity.
     *
     * @param db database connection or fixture catalog
     * @param row row selected for display or persistence
     * @param position reader location or index within the current sequence
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void writePosition(Connection db, ArchiveCatalog.Row row, String position) throws SQLException {
        try (var update = db.prepareStatement("UPDATE trash_entries SET metadata=? WHERE id=?")) {
            update.setString(1, JSON.toJson(row.metadata(row.tags(), position, null)));
            update.setString(2, row.id());
            update.executeUpdate();
        }
    }

    /**
     * Journals the selected paths and moves their contents into recoverable storage.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param selected value or rows currently selected
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if server bindings protect any selected item or the trash move cannot be completed
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static LocalArchive.Snapshot trash(LocalArchive archive, List<String> selected) throws IOException, SQLException {
        recover(archive);
        Path root = archive.getRoot();
        var sources = ArchiveFiles.sources(root, selected);
        ensureStore(root);
        var plans = new ArrayList<Plan>();
        var operation = new Operation(UUID.randomUUID().toString(), "TRASH", plans);
        try (var db = open(archive)) {
            db.setAutoCommit(false);
            var bound = ArchiveFiles.serverBoundPaths(db);
            for (Path source : sources) {
                String original = key(root, source);
                if (bound.stream().anyMatch(path -> within(path, original)))
                    throw new IOException("Die Auswahl enthält noch synchronisierte oder nicht abschließend geprüfte E-Mails.");
            }
            var cachedFolders = ArchiveCatalog.folders(db);
            for (Path source : sources) {
                String original = key(root, source), id = UUID.randomUUID().toString();
                String storage = DIRECTORY + "/" + id + "/" + source.getFileName();
                var before = ArchiveCatalog.entriesAt(db, List.of(original));
                var after = new LinkedHashMap<>(before);
                var activePaths = new HashMap<String, ArchiveCatalog.Row>();
                before.values().stream().filter(row -> !row.retired()).forEach(row -> activePaths.put(row.path(), row));
                var discovered = new ArrayList<LocalArchive.Entry>();
                var observed = new HashSet<String>();
                Files.walkFileTree(source, new SimpleFileVisitor<>() {
                    @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        return dir.getFileName().toString().startsWith(".archiver-delete-")
                                ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        if (!attrs.isRegularFile()) throw new IOException("Kein regulärer Archiveintrag: " + file);
                        String name = file.getFileName().toString();
                        if (name.equals(FolderRules.FILE_NAME) || name.startsWith(".archiver-import-")
                                || name.startsWith(".archiver-rules-")) return FileVisitResult.CONTINUE;
                        String path = key(root, file), digest = DocumentIdentity.digest(file);
                        observed.add(path);
                        var known = activePaths.get(path);
                        if (known != null && !Objects.equals(known.digest(), digest))
                            throw new IOException("Datei wurde verändert. Bitte zuerst neu einlesen: " + path);
                        if (known == null) {
                            boolean allowed = Placement.destination(root, key(root, file.getParent()), false)
                                    .formats().allows(FolderRules.extension(name));
                            var row = DocumentIdentity.newRow(new DocumentIdentity.Observation(path, digest, allowed),
                                    DocumentIdentity.now(), List.of());
                            after.put(row.id(), row);
                            discovered.add(entry(row, row.path()));
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
                if (!observed.containsAll(activePaths.keySet()))
                    throw new IOException("Der Ordnerinhalt wurde verändert. Bitte zuerst neu einlesen: " + original);
                // Deleted pending metadata belongs to the same recoverable archive operation.
                var folders = cachedFolders.stream().filter(folder -> within(folder.path(), original)).toList();
                try (var insert = db.prepareStatement("INSERT INTO trash_items VALUES(?,?,?,?,?,'PREPARED','',?)")) {
                    insert.setString(1, id); insert.setString(2, original); insert.setString(3, storage);
                    insert.setString(4, Instant.now().toString()); insert.setBoolean(5, Files.isDirectory(source));
                    insert.setString(6, JSON.toJson(folders)); insert.executeUpdate();
                }
                try (var insert = db.prepareStatement("INSERT INTO trash_entries VALUES(?,?,?,?,?)")) {
                    for (var row : after.values()) {
                        insert.setString(1, row.id()); insert.setString(2, id); insert.setString(3, row.path());
                        insert.setBoolean(4, row.retired()); insert.setString(5, JSON.toJson(row)); insert.addBatch();
                    }
                    insert.executeBatch();
                }
                ArchiveCatalog.reconcile(db, before, after);
                DocumentIndex.indexNew(db, root, discovered);
                plans.add(new Plan(id, original, storage, folders));
            }
            saveOperation(db, operation);
            db.commit();
        }
        execute(archive, operation);
        return snapshot(archive);
    }

    /**
     * Journals the restoration and returns a trashed item to the requested location.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param id identifier of the retained trash item
     * @param folder folder within the current archive or mailbox scope
     * @param name name used to register, select or present the item
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the retained item cannot be restored at the chosen destination
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static LocalArchive.Snapshot restore(LocalArchive archive, String id, String folder, String name)
            throws IOException, SQLException {
        recover(archive);
        Path root = archive.getRoot();
        var destination = Placement.destination(root, folder, false);
        Path target = Placement.file(root, destination.directory(), name);
        var operationId = UUID.randomUUID().toString();
        Operation operation;
        try (var db = open(archive)) {
            db.setAutoCommit(false);
            var item = requireItem(db, id);
            if (!item.state().equals("TRASHED")) throw new IOException("Dieser Papierkorbeintrag kann derzeit nicht wiederhergestellt werden.");
            if (!item.directory() && !FolderRules.extension(item.originalPath()).equals(FolderRules.extension(name)))
                throw new IOException("Die Dateiendung muss erhalten bleiben.");
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(target.toString());
            var existing = ArchiveCatalog.entriesAt(db, List.of(key(root, target)));
            if (existing.values().stream().anyMatch(row -> !row.retired()))
                throw new IOException("Der Zielpfad ist noch im Katalog belegt. Bitte neu einlesen oder einen anderen Namen wählen.");
            Path payload = checked(root, item.storagePath());
            var contents = ArchiveFiles.inspectMove(root, payload, target, destination.formats());
            for (var row : rows(db, id).values()) {
                if (!row.retired() && !Objects.equals(row.digest(), DocumentIdentity.digest(
                        payload.resolve(Path.of(item.originalPath()).relativize(Path.of(row.path()))))))
                    throw new IOException("Der Papierkorbinhalt wurde verändert: " + row.path());
            }
            operation = new Operation(operationId, "RESTORE", List.of(
                    new Plan(id, item.storagePath(), key(root, target), contents.folders())));
            state(db, id, "RESTORING", "");
            saveOperation(db, operation);
            db.commit();
        }
        execute(archive, operation);
        return snapshot(archive);
    }

    /**
     * Purges all items currently retained by the archive trash.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static LocalArchive.Snapshot empty(LocalArchive archive) throws IOException, SQLException {
        recover(archive);
        List<LocalArchive.TrashItem> items;
        try (var db = open(archive)) { items = items(db); }
        return purgeItems(archive, items);
    }

    /**
     * Permanently removes the selected trash item and its stored content.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param ids identifiers included in this operation
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if no items were selected or retained content cannot be removed
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static LocalArchive.Snapshot purge(LocalArchive archive, List<String> ids) throws IOException, SQLException {
        if (ids.isEmpty()) throw new IOException("Bitte mindestens einen Papierkorbeintrag auswählen.");
        recover(archive);
        List<LocalArchive.TrashItem> selected;
        var wanted = Set.copyOf(ids);
        try (var db = open(archive)) { selected = items(db).stream().filter(item -> wanted.contains(item.id())).toList(); }
        return purgeItems(archive, selected);
    }

    /**
     * Executes the journaled deletion of a set of retained items.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param items selected or retained items to process
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static LocalArchive.Snapshot purgeItems(LocalArchive archive, List<LocalArchive.TrashItem> items)
            throws IOException, SQLException {
        for (var item : items) {
            if (!item.state().equals("TRASHED")) continue; // An existing purge journal owns retrying failures.
            var operation = new Operation(UUID.randomUUID().toString(), "PURGE", List.of(
                    new Plan(item.id(), item.storagePath(), item.storagePath(), List.of())));
            try (var db = open(archive)) {
                db.setAutoCommit(false);
                state(db, item.id(), "PURGING", "");
                saveOperation(db, operation);
                db.commit();
            }
            try { execute(archive, operation); }
            catch (IOException | SQLException failure) { error(archive, operation, failure); }
        }
        return snapshot(archive);
    }

    /**
     * Completes pending trash operations before the archive is presented for editing.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void recoverOnOpen(LocalArchive archive) throws IOException, SQLException {
        Path database = archive.getRoot().resolve(LocalArchive.DATABASE_NAME);
        if (!Files.exists(database)) return;
        try (var db = ArchiveCatalog.open(database, true)) {
            if (!ArchiveCatalog.hasTable(db, "trash_operations")) return;
        } catch (SQLException unrecognizedDatabase) {
            // Preserve normal database validation in cachedSnapshot/refresh, including its exception type.
            return;
        }
        recover(archive);
    }

    /**
     * Resumes pending operations recorded in the trash journal.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @throws IOException if pending cleanup requires a writable archive or journal recovery fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void recover(LocalArchive archive) throws IOException, SQLException {
        Path database = archive.getRoot().resolve(LocalArchive.DATABASE_NAME);
        if (!Files.exists(database)) return;
        var operations = new ArrayList<Operation>();
        try (var db = ArchiveCatalog.open(database, archive.isReadOnly())) {
            if (!ArchiveCatalog.hasTable(db, "trash_operations")) return;
            try (var sql = db.createStatement(); var rows = sql.executeQuery("SELECT payload FROM trash_operations ORDER BY rowid")) {
                while (rows.next()) operations.add(JSON.fromJson(rows.getString(1), Operation.class));
            }
        }
        if (archive.isReadOnly() && !operations.isEmpty())
            throw new IOException("Offene Papierkorboperationen: Bitte das Archiv zunächst beschreibbar öffnen.");
        for (var operation : operations) {
            try { replay(archive, operation); }
            catch (IOException | SQLException failure) {
                error(archive, operation, failure);
                if (!operation.action().equals("PURGE")) throw failure;
            }
        }
    }

    /**
     * Executes a journaled trash operation against filesystem and catalog.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param operation operation to run or journal entry to recover
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void execute(LocalArchive archive, Operation operation) throws IOException, SQLException {
        try { replay(archive, operation); }
        catch (IOException | SQLException failure) {
            if (!operation.action().equals("PURGE")) {
                boolean reversed = true;
                var plans = new ArrayList<>(operation.plans()); Collections.reverse(plans);
                for (var plan : plans) {
                    Path source = checked(archive.getRoot(), plan.source()), target = checked(archive.getRoot(), plan.target());
                    try {
                        if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS) && Files.exists(target, LinkOption.NOFOLLOW_LINKS))
                            Files.move(target, source);
                    } catch (IOException rollback) { reversed = false; failure.addSuppressed(rollback); }
                }
                if (reversed) cancel(archive, operation);
            }
            throw failure;
        }
    }

    /**
     * Repeats the journaled filesystem and catalog steps during recovery.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param operation operation to run or journal entry to recover
     * @throws IOException if the journal action is invalid or its filesystem operation fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void replay(LocalArchive archive, Operation operation) throws IOException, SQLException {
        Path root = archive.getRoot();
        if (!Set.of("TRASH", "RESTORE", "PURGE").contains(operation.action())) throw new IOException("Unbekannte Papierkorboperation.");
        try (var db = open(archive)) {
            if (operation.action().equals("PURGE") && operation.plans().size() == 1
                    && findItem(db, operation.plans().getFirst().item()) == null) {
                try (var remove = db.prepareStatement("DELETE FROM trash_operations WHERE id=?")) {
                    remove.setString(1, operation.id()); remove.executeUpdate();
                }
                return;
            }
            for (var plan : operation.plans()) {
                var item = requireItem(db, plan.item());
                try { UUID.fromString(item.id()); }
                catch (IllegalArgumentException invalid) { throw new IOException("Ungültige Papierkorbkennung.", invalid); }
                String expected = DIRECTORY + "/" + item.id() + "/" + Path.of(item.originalPath()).getFileName();
                if (!item.storagePath().equals(expected) || internal(root, checked(root, item.originalPath())))
                    throw new IOException("Ungültige Papierkorbzuordnung.");
                boolean valid = switch (operation.action()) {
                    case "TRASH" -> plan.source().equals(item.originalPath()) && plan.target().equals(expected);
                    case "RESTORE" -> plan.source().equals(expected) && !internal(root, checked(root, plan.target()));
                    default -> plan.source().equals(expected) && plan.target().equals(expected);
                };
                if (!valid) throw new IOException("Papierkorbjournal und Eintrag passen nicht zusammen.");
            }
        }
        for (var plan : operation.plans()) {
            Path source = checked(root, plan.source()), target = checked(root, plan.target());
            if (operation.action().equals("PURGE")) {
                ensureStore(root);
                Path container = target.getParent();
                if (Files.exists(container, LinkOption.NOFOLLOW_LINKS)) ArchiveFiles.removeTree(container);
                continue;
            }
            if (operation.action().equals("TRASH")) {
                ensureStore(root);
                if (!Files.exists(target.getParent(), LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(target.getParent());
            }
            boolean from = Files.exists(source, LinkOption.NOFOLLOW_LINKS), to = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            if (from && !to) Files.move(source, target);
            else if (from || !to) throw new IOException("Papierkorboperation kann nicht eindeutig abgeschlossen werden: " + plan.source());
        }
        try (var db = open(archive)) {
            db.setAutoCommit(false);
            try (var query = db.prepareStatement("SELECT 1 FROM trash_operations WHERE id=?")) {
                query.setString(1, operation.id());
                try (var row = query.executeQuery()) { if (!row.next()) return; }
            }
            for (var plan : operation.plans()) {
                var item = requireItem(db, plan.item());
                var metadata = rows(db, item.id());
                var move = new ArchiveFiles.Relocation(checked(root, plan.source()), checked(root, plan.target()));
                ArchiveFiles.updateMailPaths(db, root, List.of(move), operation.action().equals("PURGE"));
                switch (operation.action()) {
                    case "TRASH" -> {
                        ArchiveCatalog.reconcile(db, metadata, Map.of());
                        ArchiveCatalog.removeFolders(db, List.of(item.originalPath()));
                        state(db, item.id(), "TRASHED", "");
                    }
                    case "RESTORE" -> {
                        var restored = new LinkedHashMap<String, ArchiveCatalog.Row>();
                        for (var row : metadata.values()) {
                            String path = plan.target() + row.path().substring(item.originalPath().length());
                            var restoredRow = new ArchiveCatalog.Row(row.id(), path, row.digest(), row.firstSeen(),
                                    true, row.retired(), row.tags(), row.position(), row.positionToResolve());
                            restored.put(row.id(), restoredRow);
                            if (!row.retired()) DocumentIndex.rename(db, row.id(), Path.of(path).getFileName().toString());
                        }
                        ArchiveCatalog.reconcile(db, Map.of(), restored);
                        saveParents(db, root, checked(root, plan.target()).getParent());
                        ArchiveCatalog.saveFolders(db, plan.folders());
                        removeItem(db, item.id());
                    }
                    case "PURGE" -> {
                        DocumentIndex.removeStale(db, metadata.keySet());
                        removeItem(db, item.id());
                    }
                    default -> throw new IOException("Unbekannte Papierkorboperation.");
                }
            }
            try (var remove = db.prepareStatement("DELETE FROM trash_operations WHERE id=?")) {
                remove.setString(1, operation.id()); remove.executeUpdate();
            }
            db.commit();
        }
        if (operation.action().equals("RESTORE"))
            for (var plan : operation.plans()) discardEmptyContainer(root, plan.source());
    }

    /**
     * Rolls back the pending trash operation when it cannot be completed.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param operation operation to run or journal entry to recover
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void cancel(LocalArchive archive, Operation operation) throws SQLException {
        try (var db = open(archive)) {
            db.setAutoCommit(false);
            for (var plan : operation.plans()) {
                if (operation.action().equals("TRASH")) removeItem(db, plan.item());
                else state(db, plan.item(), "TRASHED", "");
            }
            try (var remove = db.prepareStatement("DELETE FROM trash_operations WHERE id=?")) {
                remove.setString(1, operation.id()); remove.executeUpdate();
            }
            db.commit();
        }
        if (operation.action().equals("TRASH"))
            for (var plan : operation.plans()) discardEmptyContainer(archive.getRoot(), plan.target());
    }

    /**
     * Removes internal storage left empty after moving or restoring an item.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param storage location or service retaining saved content
     */
    private static void discardEmptyContainer(Path root, String storage) {
        Path parent = root.resolve(storage).normalize().getParent();
        if (parent == null || !Objects.equals(parent.getParent(), root.resolve(DIRECTORY))) return;
        try {
            UUID.fromString(parent.getFileName().toString());
            Files.deleteIfExists(parent); // Never remove an unexpected file left inside it.
        } catch (IOException | IllegalArgumentException ignored) { /* Empty-directory housekeeping can be retried independently. */ }
    }

    /**
     * Records folder ancestry needed to restore the original subtree.
     *
     * @param db database connection or fixture catalog
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param directory filesystem directory on which the operation acts
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void saveParents(Connection db, Path root, Path directory) throws IOException, SQLException {
        var folders = new ArrayList<LocalArchive.Folder>();
        for (Path path = directory; path != null && path.startsWith(root); path = path.getParent())
            folders.add(new LocalArchive.Folder(key(root, path), path.equals(root) ? null : key(root, path.getParent()),
                    path.getFileName().toString(), FolderRules.read(path)));
        ArchiveCatalog.saveMissingFolders(db, folders);
    }

    /**
     * Loads catalog rows associated with an individual trash item.
     *
     * @param db database connection or fixture catalog
     * @param id identifier of the retained trash item
     * @return catalog rows associated with an individual trash item
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static Map<String, ArchiveCatalog.Row> rows(Connection db, String id) throws SQLException {
        var result = new LinkedHashMap<String, ArchiveCatalog.Row>();
        try (var query = db.prepareStatement("SELECT metadata FROM trash_entries WHERE trash_id=?")) {
            query.setString(1, id);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    var row = JSON.fromJson(rows.getString(1), ArchiveCatalog.Row.class);
                    result.put(row.id(), row);
                }
            }
        }
        return result;
    }

    /**
     * Loads the selected trash item or rejects the stale selection.
     *
     * @param db database connection or fixture catalog
     * @param id identifier of the retained trash item
     * @return entry targeted by the operation
     * @throws IOException if the selected item has already been removed from the trash
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static LocalArchive.TrashItem requireItem(Connection db, String id) throws IOException, SQLException {
        var item = findItem(db, id);
        if (item == null) throw new IOException("Papierkorbeintrag ist nicht mehr vorhanden.");
        return item;
    }

    /**
     * Locates the entry identified by its stored identifier.
     *
     * @param db database connection or fixture catalog
     * @param id identifier of the retained trash item
     * @return the entry identified by its stored identifier
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static LocalArchive.TrashItem findItem(Connection db, String id) throws SQLException {
        try (var query = db.prepareStatement("SELECT id,original_path,storage_path,deleted_at,directory,state,error FROM trash_items WHERE id=?")) {
            query.setString(1, id);
            try (var rows = query.executeQuery()) {
                return rows.next() ? new LocalArchive.TrashItem(rows.getString(1), rows.getString(2), rows.getString(3),
                        Instant.parse(rows.getString(4)), rows.getBoolean(5), rows.getString(6), rows.getString(7)) : null;
            }
        }
    }

    /**
     * Deletes the trash record for the completed purge or restoration.
     *
     * @param db database connection or fixture catalog
     * @param id identifier of the retained trash item
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void removeItem(Connection db, String id) throws SQLException {
        for (String table : List.of("trash_entries", "trash_items"))
            try (var remove = db.prepareStatement("DELETE FROM " + table + " WHERE " + (table.equals("trash_items") ? "id" : "trash_id") + "=?")) {
                remove.setString(1, id); remove.executeUpdate();
            }
    }

    /**
     * Updates the persisted recovery state of the trash item.
     *
     * @param db database connection or fixture catalog
     * @param id identifier of the retained trash item
     * @param state state captured for subsequent processing
     * @param error diagnostic retained for presentation or retry
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void state(Connection db, String id, String state, String error) throws SQLException {
        try (var update = db.prepareStatement("UPDATE trash_items SET state=?,error=? WHERE id=?")) {
            update.setString(1, state); update.setString(2, error); update.setString(3, id); update.executeUpdate();
        }
    }

    /**
     * Records why the remaining trash operation could not be completed.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param operation operation to run or journal entry to recover
     * @param failure error to report or callback receiving a failure
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void error(LocalArchive archive, Operation operation, Exception failure) throws SQLException {
        try (var db = open(archive)) {
            for (var plan : operation.plans()) try (var update = db.prepareStatement("UPDATE trash_items SET error=? WHERE id=?")) {
                update.setString(1, Objects.toString(failure.getMessage(), failure.getClass().getSimpleName()));
                update.setString(2, plan.item()); update.executeUpdate();
            }
        }
    }

    /**
     * Writes the operation journal before changing archived files.
     *
     * @param db database connection or fixture catalog
     * @param operation operation to run or journal entry to recover
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void saveOperation(Connection db, Operation operation) throws SQLException {
        try (var insert = db.prepareStatement("INSERT INTO trash_operations VALUES(?,?)")) {
            insert.setString(1, operation.id()); insert.setString(2, JSON.toJson(operation)); insert.executeUpdate();
        }
    }

    /**
     * Restores the original archive-relative location in the catalog representation of a trashed file.
     *
     * @param row row selected for display or persistence
     * @param physical resolved filesystem location
     * @return entry carrying its resolved identity and current metadata
     */
    private static LocalArchive.Entry entry(ArchiveCatalog.Row row, String physical) {
        Path original = Path.of(row.path());
        return new LocalArchive.Entry(physical, original.getParent() == null ? "" : original.getParent().toString().replace('\\', '/'),
                original.getFileName().toString(), FolderRules.extension(original.getFileName().toString()),
                row.firstSeen(), row.allowed(), row.id(), row.tags(), row.position(), row.positionToResolve(), row.digest(), "", "");
    }

    /**
     * Prepares internal trash storage and validates its location.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @throws IOException if the trash location is unsafe or its directories cannot be created
     */
    private static void ensureStore(Path root) throws IOException {
        Path store = root.resolve(DIRECTORY);
        if (!Files.exists(store, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(store);
        if (!Files.isDirectory(store, LinkOption.NOFOLLOW_LINKS) || !store.equals(store.toRealPath()))
            throw new IOException("Kein sicherer Papierkorbordner: " + store);
        Path marker = store.resolve(".archiver-trash");
        if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
            try (var children = Files.list(store)) {
                if (children.findAny().isPresent()) throw new IOException("Der vorhandene .Trash-Ordner gehört nicht zu Archiver.");
            }
            Files.writeString(marker, MARKER, StandardOpenOption.CREATE_NEW);
        }
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || !Files.readString(marker).equals(MARKER))
            throw new IOException("Unbekanntes Papierkorbformat.");
    }

    /**
     * Resolves a trash operation path and enforces the archive boundary.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param relative path relative to the archive root
     * @return location of the file or archive entry
     * @throws IOException if the resolved journal path would escape its permitted storage root
     */
    private static Path checked(Path root, String relative) throws IOException {
        Path path = root.resolve(relative).normalize();
        if (Path.of(relative).isAbsolute() || !path.startsWith(root) || path.equals(root)) throw new IOException("Ungültiger Papierkorbpfad.");
        Path parent = path.getParent();
        while (parent != null && !Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) parent = parent.getParent();
        if (parent == null || !parent.equals(parent.toRealPath()) || Files.isSymbolicLink(path)) throw new IOException("Papierkorbpfad wurde verändert.");
        return path;
    }

    /**
     * Opens the archive catalog for a trash operation.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @return the archive catalog for a trash operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static Connection open(LocalArchive archive) throws SQLException {
        return ArchiveCatalog.open(archive.getRoot().resolve(LocalArchive.DATABASE_NAME), false);
    }
    /**
     * Loads the current catalog-backed archive snapshot.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @return the current catalog-backed archive snapshot
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static LocalArchive.Snapshot snapshot(LocalArchive archive) throws SQLException {
        return archive.cachedSnapshot().orElseThrow();
    }
    /**
     * Tests whether the candidate lies at or below the specified directory boundary.
     *
     * @param path location of the file or archive entry
     * @param parent archive-relative path tested as the candidate ancestor
     * @return true when the candidate lies at or below the specified directory boundary
     */
    private static boolean within(String path, String parent) { return path.equals(parent) || path.startsWith(parent + "/"); }
    /**
     * Converts a storage location to the portable archive-relative path.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param path location of the file or archive entry
     * @return stable lookup key used by the archive
     */
    private static String key(Path root, Path path) { return root.relativize(path).toString().replace('\\', '/'); }
    /** Restricts construction to the static operations on this type. */
    private TrashStore() {}
}
