package de.neitzel.archiver.core;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.*;
import java.util.*;

/** One publication boundary for local filesystem, document catalog and search mutations. */
final class ArchiveFiles {
    /**
     * Inventory of folders and files below a selection considered for relocation.
     *
     * @param folders folder names or records in the current scope
     * @param files files affected by the current selection or scan
     */
    record Contents(List<LocalArchive.Folder> folders, List<Path> files) {
        /** Empty option in the contents selection. */
        static final Contents EMPTY = new Contents(List.of(), List.of());
    }
    /**
     * Validated source-to-destination move with the subtree affected by the operation.
     *
     * @param source filesystem path supplying the document to process
     * @param target filesystem destination of the operation
     * @param contents entries or view associated with the current folder
     */
    record Relocation(Path source, Path target, Contents contents) {
        /**
         * Initializes the relocation for archive files with the supplied source.
         *
         * @param source filesystem path supplying the document to process
         * @param target filesystem destination of the operation
         */
        Relocation(Path source, Path target) { this(source, target, Contents.EMPTY); }
    }

    /**
     * Reads the archive folders registered as local mail accounts.
     *
     * @param db database connection or fixture catalog
     * @return roots
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Set<String> mailAccountRoots(Connection db) throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "accounts")) return Set.of();
        var roots = new HashSet<String>();
        try (var sql = db.createStatement();
             var rows = sql.executeQuery("SELECT root FROM accounts WHERE root NOT LIKE '.Trash/%'")) {
            while (rows.next()) roots.add(rows.getString(1));
        }
        return roots;
    }

    /**
     * Collects archive paths whose server bindings restrict relocation and deletion.
     *
     * @param db database connection or fixture catalog
     * @return distinct matching values
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Set<String> serverBoundPaths(Connection db) throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "remote_file") || !ArchiveCatalog.hasTable(db, "accounts")) return Set.of();
        var paths = new HashSet<String>();
        try (var sql = db.createStatement(); var rows = sql.executeQuery("""
                SELECT a.root, r.path FROM remote_file r JOIN accounts a
                ON a.id=r.owner AND a.active=r.source WHERE r.present<>0 AND a.root NOT LIKE '.Trash/%'
                """)) {
            while (rows.next()) {
                String root = rows.getString(1);
                paths.add(root.isEmpty() ? rows.getString(2) : root + "/" + rows.getString(2));
            }
        }
        return Set.copyOf(paths);
    }

    /**
     * Validates the entire selection before moving it to the requested folder.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param selected value or rows currently selected
     * @param folder folder within the current archive or mailbox scope
     * @param names ordered names or patterns considered by the operation
     * @param expected expected state or content used for verification
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if source or destination is ineligible, a collision occurs or relocation fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static LocalArchive.Snapshot move(LocalArchive archive, List<String> selected, String folder,
                                      Map<String, String> names, LocalArchive.Entry expected) throws IOException, SQLException {
        Path root = archive.getRoot();
        var destination = Placement.destination(root, folder, false);
        var sources = sources(root, selected);
        var plan = new ArrayList<Relocation>();
        var targets = new HashSet<Path>();
        for (Path source : sources) {
            Path target = Placement.file(root, destination.directory(),
                    names.getOrDefault(key(root, source), source.getFileName().toString()));
            if (source.equals(target)) continue;
            if (target.startsWith(source)) throw new IOException("Ein Ordner kann nicht in seinen eigenen Unterbaum verschoben werden.");
            if (!targets.add(target) || Files.exists(target, LinkOption.NOFOLLOW_LINKS))
                throw new FileAlreadyExistsException(target.toString());
            plan.add(new Relocation(source, target, inspectMove(root, source, target, destination.formats())));
        }
        return change(archive, sources, plan, expected);
    }

    /**
     * Moves the validated selection into recoverable archive trash.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param selected value or rows currently selected
     * @return refreshed inventory reflecting the completed archive operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static LocalArchive.Snapshot delete(LocalArchive archive, List<String> selected) throws IOException, SQLException {
        return TrashStore.trash(archive, selected);
    }

    /**
     * Coordinates filesystem moves with the corresponding catalog and search updates.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param sources original paths or remote sources to process
     * @param plan filesystem and catalog changes to execute
     * @param expected expected state or content used for verification
     * @return new state to publish
     * @throws IOException if files changed, an active server binding prohibits the mutation or a move fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static LocalArchive.Snapshot change(LocalArchive archive, List<Path> sources,
            List<Relocation> plan, LocalArchive.Entry expected) throws IOException, SQLException {
        Path root = archive.getRoot();
        var completed = new ArrayList<Relocation>();
        try (var db = ArchiveCatalog.open(root.resolve(LocalArchive.DATABASE_NAME), false)) {
            db.setAutoCommit(false);
            try {
                var bound = serverBoundPaths(db);
                for (Path source : sources) {
                    String path = key(root, source);
                    if (bound.stream().anyMatch(p -> within(p, path)))
                        throw new IOException("Verschieben nicht möglich: Die Auswahl enthält E-Mails, die beim letzten Abgleich noch auf dem Server waren oder nicht abschließend geprüft wurden.");
                }
                var scopes = new ArrayList<String>();
                plan.forEach(p -> {
                    scopes.add(key(root, p.source()));
                    scopes.add(key(root, p.target()));
                });
                var before = ArchiveCatalog.entriesAt(db, scopes);
                if (expected != null && plan.isEmpty()) {
                    var row = ArchiveCatalog.find(db, expected.id());
                    if (row != null) before.put(row.id(), row);
                }
                if (expected != null) archive.requireActive(before, expected);
                var after = new LinkedHashMap<>(before);
                // A target removed outside the app may still have a catalog identity.
                // Keep its metadata as pending instead of colliding with the incoming identity.
                for (var row : before.values()) {
                    if (!row.retired() && plan.stream().anyMatch(p -> within(row.path(), key(root, p.target())))
                            && plan.stream().noneMatch(p -> within(row.path(), key(root, p.source()))))
                        after.put(row.id(), row.retiredCopy());
                }
                for (var row : before.values()) {
                    var relocation = plan.stream().filter(p -> within(row.path(), key(root, p.source())))
                            .findFirst().orElse(null);
                    if (relocation == null) continue;
                    if (!row.retired() && (expected == null || !expected.id().equals(row.id()))) {
                        Path file = root.resolve(row.path());
                        if (!Objects.equals(row.digest(), DocumentIdentity.digest(file)))
                            throw new IOException("Ein Archiveintrag hat sich geändert. Bitte zuerst neu einlesen: " + row.path());
                    }
                    String path = relocate(root, row.path(), relocation);
                    after.put(row.id(), new ArchiveCatalog.Row(row.id(), path, row.digest(), row.firstSeen(),
                            row.retired() ? row.allowed() : true, row.retired(), row.tags(), row.position(), row.positionToResolve()));
                }
                var known = before.values().stream().filter(row -> !row.retired())
                        .map(ArchiveCatalog.Row::path).collect(java.util.stream.Collectors.toSet());
                for (var relocation : plan) for (var file : relocation.contents().files()) {
                    if (known.contains(key(root, file))) continue;
                    var row = DocumentIdentity.newRow(new DocumentIdentity.Observation(
                            relocate(root, key(root, file), relocation), DocumentIdentity.digest(file), true),
                            DocumentIdentity.now(), List.of());
                    after.put(row.id(), row);
                }
                updateMailPaths(db, root, plan, false);
                ArchiveCatalog.reconcile(db, before, after);
                for (var relocation : plan) {
                    Files.move(relocation.source(), relocation.target());
                    completed.add(relocation);
                }
                updateFolders(db, root, plan);
                updateSearch(db, root, before, after);
                var updated = archive.cachedSnapshot(db);
                db.commit();
                return updated;
            } catch (IOException | SQLException | RuntimeException failure) {
                try { db.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                Collections.reverse(completed);
                boolean restored = true;
                for (var relocation : completed) {
                    try { Files.move(relocation.target(), relocation.source()); }
                    catch (IOException rollback) { restored = false; failure.addSuppressed(rollback); }
                }
                if (restored) completed.clear();
                throw failure;
            }
        }
    }

    /**
     * Resolves selected source paths and rejects invalid or overlapping selections.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param selected value or rows currently selected
     * @return ordered results
     * @throws IOException if the selection is empty, overlaps internal storage or no longer exists
     */
    static List<Path> sources(Path root, List<String> selected) throws IOException {
        if (selected.isEmpty()) throw new IOException("Bitte mindestens einen Eintrag auswählen.");
        var paths = new TreeSet<Path>(Comparator.comparingInt(Path::getNameCount).thenComparing(Path::toString));
        for (String value : selected) {
            Path path = root.resolve(value).normalize();
            if (Path.of(value).isAbsolute() || !path.startsWith(root) || TrashStore.internal(root, path) || path.equals(root)
                    || !path.equals(path.toRealPath()) || Files.isSymbolicLink(path))
                throw new IOException("Ungültiger Archiveintrag: " + value);
            String name = path.getFileName().toString();
            if (name.equals(FolderRules.FILE_NAME) || name.startsWith(".archiver-")
                    || path.getParent().equals(root) && LocalArchive.isCatalogFile(name))
                throw new IOException("Die Archivkonfiguration kann nicht verändert werden: " + value);
            if (paths.stream().noneMatch(path::startsWith)) paths.add(path);
        }
        // A parent can occur later in the caller's order.
        return paths.stream().filter(p -> paths.stream().noneMatch(other -> !p.equals(other) && p.startsWith(other))).toList();
    }

    /**
     * Checks source and destination constraints before mutating filesystem or catalog paths.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param source filesystem path supplying the document to process
     * @param target filesystem destination of the operation
     * @param inherited effective value inherited from the containing folder
     * @return files and directories in the affected subtree
     * @throws IOException if the source cannot be inspected as an eligible file or directory
     */
    static Contents inspectMove(Path root, Path source, Path target, FolderRules.Effective inherited) throws IOException {
        var rules = new HashMap<Path, FolderRules.Effective>();
        var folders = new ArrayList<LocalArchive.Folder>();
        var files = new ArrayList<Path>();
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (dir.getFileName().toString().startsWith(".archiver-delete-")) return FileVisitResult.SKIP_SUBTREE;
                var local = FolderRules.read(dir);
                rules.put(dir, local.applyTo(dir.equals(source) ? inherited : rules.get(dir.getParent())));
                Path moved = target.resolve(source.relativize(dir));
                folders.add(new LocalArchive.Folder(key(root, moved), key(root, moved.getParent()),
                        moved.getFileName().toString(), local));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile()) throw new IOException("Kein regulärer Archiveintrag: " + file);
                String name = file.getFileName().toString();
                if (name.equals(FolderRules.FILE_NAME) || name.startsWith(".archiver-import-")
                        || name.startsWith(".archiver-rules-")) return FileVisitResult.CONTINUE;
                var effective = file.equals(source) ? inherited : rules.get(file.getParent());
                if (!effective.allows(FolderRules.extension(name)))
                    throw new IOException(LocalArchive.DISALLOWED_FORMAT + ": " + file);
                files.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        return new Contents(List.copyOf(folders), List.copyOf(files));
    }

    /**
     * Updates folder inventory for the affected move.
     *
     * @param db database connection or fixture catalog
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param plan filesystem and catalog changes to execute
     * @throws SQLException if the archive catalog cannot execute the database operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private static void updateFolders(Connection db, Path root, List<Relocation> plan)
            throws SQLException, IOException {
        var paths = new ArrayList<String>();
        for (var move : plan) {
            paths.add(key(root, move.source()));
            paths.add(key(root, move.target()));
        }
        ArchiveCatalog.removeFolders(db, paths);
        var parents = new LinkedHashMap<String, LocalArchive.Folder>();
        for (var move : plan) {
            for (Path parent = move.target().getParent(); parent != null && parent.startsWith(root); parent = parent.getParent()) {
                String path = key(root, parent);
                if (parents.containsKey(path)) break;
                parents.put(path, new LocalArchive.Folder(path, parent.equals(root) ? null : key(root, parent.getParent()),
                        parent.getFileName().toString(), FolderRules.read(parent)));
            }
        }
        ArchiveCatalog.saveMissingFolders(db, List.copyOf(parents.values()));
        for (var move : plan) ArchiveCatalog.saveFolders(db, move.contents().folders());
    }

    /**
     * Rewrites the search rows affected by changed archive paths.
     *
     * @param db database connection or fixture catalog
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param before catalog entries indexed by path before applying the relocation
     * @param after catalog entries indexed by path after applying the relocation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void updateSearch(Connection db, Path root, Map<String, ArchiveCatalog.Row> before,
                                      Map<String, ArchiveCatalog.Row> after) throws SQLException {
        var removed = new HashSet<String>();
        before.forEach((id, previous) -> {
            var current = after.get(id);
            if (current == null || current.retired()) removed.add(id);
        });
        DocumentIndex.removeStale(db, removed);
        var added = new ArrayList<LocalArchive.Entry>();
        for (var row : after.values()) {
            if (row.retired()) continue;
            String name = root.resolve(row.path()).getFileName().toString();
            if (before.containsKey(row.id())) DocumentIndex.rename(db, row.id(), name);
            else added.add(new LocalArchive.Entry(row.path(), key(root, root.resolve(row.path()).getParent()), name,
                    FolderRules.extension(name), row.firstSeen(), row.allowed(), row.id(), row.tags(),
                    row.position(), row.positionToResolve(), row.digest(), "", ""));
        }
        DocumentIndex.indexNew(db, root, added);
    }

    /**
     * Updates local paths recorded in mail bindings after relocation.
     *
     * @param db database connection or fixture catalog
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param plan filesystem and catalog changes to execute
     * @param delete action for removing the current selection
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void updateMailPaths(Connection db, Path root, List<Relocation> plan, boolean delete)
            throws SQLException {
        if (!ArchiveCatalog.hasTable(db, "accounts")) return;
        var accounts = new LinkedHashMap<Long, String>();
        try (var sql = db.createStatement(); var rows = sql.executeQuery("SELECT id,root FROM accounts")) {
            while (rows.next()) accounts.put(rows.getLong(1), rows.getString(2));
        }
        for (var account : accounts.entrySet()) {
            String accountRoot = account.getValue();
            var whole = plan.stream().filter(p -> within(accountRoot, key(root, p.source()))).findFirst().orElse(null);
            if (whole != null) {
                if (delete) {
                    if (ArchiveCatalog.hasTable(db, "sources"))
                        for (String table : List.of("jmap_state", "jmap_object", "jmap_account"))
                            if (ArchiveCatalog.hasTable(db, table)) execute(db, "DELETE FROM " + table
                                    + " WHERE source IN (SELECT id FROM sources WHERE owner=?)", account.getKey());
                    for (String table : List.of("mail", "folder", "placement", "observed_file", "remote_file", "sources"))
                        if (ArchiveCatalog.hasTable(db, table)) execute(db, "DELETE FROM " + table + " WHERE owner=?", account.getKey());
                    execute(db, "DELETE FROM accounts WHERE id=?", account.getKey());
                } else try (var update = db.prepareStatement("UPDATE accounts SET root=?,needs_verify=1 WHERE id=?")) {
                    update.setString(1, relocate(root, accountRoot, whole));
                    update.setLong(2, account.getKey());
                    update.executeUpdate();
                }
                continue;
            }
            // Derived mail search and ownership of old paths must not survive local relocation.
            for (String table : List.of("mail", "folder", "placement", "observed_file")) {
                if (!ArchiveCatalog.hasTable(db, table)) continue;
                try (var remove = db.prepareStatement("DELETE FROM " + table + " WHERE owner=? AND (path=? OR (path>=? AND path<?))")) {
                    for (var move : plan) {
                        String full = key(root, move.source());
                        if (!accountRoot.isEmpty() && !within(full, accountRoot)) continue;
                        String relative = accountRoot.isEmpty() ? full : full.substring(accountRoot.length() + 1);
                        remove.setLong(1, account.getKey());
                        ArchiveCatalog.bindPath(remove, 2, relative);
                        remove.addBatch();
                    }
                    remove.executeBatch();
                }
            }
        }
    }

    /**
     * Runs the prepared catalog update for one row identifier.
     *
     * @param db database connection or fixture catalog
     * @param sql SQL statement executed against the local catalog
     * @param id identifier used to look up the corresponding record
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void execute(Connection db, String sql, long id) throws SQLException {
        try (var update = db.prepareStatement(sql)) { update.setLong(1, id); update.executeUpdate(); }
    }

    /**
     * Updates a stored location after an archive document moves.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param path location of the file or archive entry
     * @param move source and target of the enclosing subtree move
     * @return archive-relative target path after applying the subtree move
     */
    private static String relocate(Path root, String path, Relocation move) {
        return key(root, move.target().resolve(move.source().relativize(root.resolve(path))));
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
     * Converts a filesystem path into a portable archive-relative key.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param path location of the file or archive entry
     * @return a filesystem path into a portable archive-relative key
     */
    private static String key(Path root, Path path) { return root.relativize(path).toString().replace('\\', '/'); }

    /**
     * Deletes the directory tree and its contents.
     *
     * @param root directory that bounds the archive or fixture filesystem operation
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static void removeTree(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(dir); return FileVisitResult.CONTINUE;
            }
        });
    }

    /** Restricts construction to the static operations on this type. */
    private ArchiveFiles() {}
}
