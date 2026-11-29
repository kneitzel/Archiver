package de.neitzel.archiver.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.sqlite.SQLiteConfig;

/** Stores portable document identity, tag, reading-position and folder information in SQLite. */
final class ArchiveCatalog {
    /** Identifier used to recognize archive catalog data. */
    private static final int APPLICATION_ID = 0x41524348;
    /** Version used by archive catalog. */
    private static final int VERSION = 9;
    /** JSON codec used for the persisted or exchanged archive data. */
    private static final Gson JSON = new Gson();
    /** Tags used by archive catalog. */
    private static final TypeToken<List<String>> TAGS = new TypeToken<>() {};

    /**
     * Persistent document identity with its current location, content fingerprint, labels and saved reading position.
     *
     * @param id identifier used to look up the corresponding record
     * @param path location of the file or archive entry
     * @param digest content fingerprint used to match document versions
     * @param firstSeen time the archive first recorded the document
     * @param allowed whether the effective folder policy admits this file
     * @param retired whether the document identity is no longer active
     * @param tags labels associated with the document
     * @param position reader location or index within the current sequence
     * @param positionToResolve saved position that must be reconciled with current content
     */
    record Row(String id, String path, String digest, Instant firstSeen, boolean allowed,
               boolean retired, List<String> tags, String position, String positionToResolve) {
        /**
         * Captures the row state with a defensive copy of the supplied collection.
         *
         * @param id identifier used to look up the corresponding record
         * @param path location of the file or archive entry
         * @param digest content fingerprint used to match document versions
         * @param firstSeen time the archive first recorded the document
         * @param allowed whether the effective folder policy admits this file
         * @param retired whether the document identity is no longer active
         * @param tags labels associated with the document
         * @param position reader location or index within the current sequence
         * @param positionToResolve saved position that must be reconciled with current content
         */
        Row {
            tags = List.copyOf(tags);
        }

        /**
         * Builds a catalog row for the newly observed path and file state.
         *
         * @param path location of the file or archive entry
         * @param digest content fingerprint used to match document versions
         * @param allowed whether the effective folder policy admits this file
         * @return row containing the resolved archive metadata
         */
        Row observedAt(String path, String digest, boolean allowed) {
            return new Row(id, path, digest, firstSeen, allowed, false, tags, position, positionToResolve);
        }

        /**
         * Preserves the document identity and metadata in an inactive catalog row.
         *
         * @return row containing the resolved archive metadata
         */
        Row retiredCopy() {
            return new Row(id, path, digest, firstSeen, allowed, true, tags, position, positionToResolve);
        }

        /**
         * Returns a copy carrying the new tags and reader-position metadata.
         *
         * @param tags labels associated with the document
         * @param position reader location or index within the current sequence
         * @param positionToResolve saved position that must be reconciled with current content
         * @return a copy carrying the new tags and reader-position metadata
         */
        Row metadata(List<String> tags, String position, String positionToResolve) {
            return new Row(id, path, digest, firstSeen, allowed, retired, tags, position, positionToResolve);
        }

        /**
         * Creates an inactive catalog identity for the detached observation.
         *
         * @return an inactive catalog identity for the detached observation
         */
        Row detach() {
            return new Row(UUID.randomUUID().toString(), path, digest, firstSeen, allowed, true,
                    tags, position, positionToResolve);
        }
    }

    /**
     * Opens the archive's SQLite catalog in the requested access mode.
     *
     * @param path location of the file or archive entry
     * @param readOnly whether archive writes are disallowed
     * @return open connection used by the operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Connection open(Path path, boolean readOnly) throws SQLException {
        boolean exists = Files.exists(path, LinkOption.NOFOLLOW_LINKS);
        if (exists && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new SQLException("Keine reguläre Archivdatenbank: " + path);
        }
        var config = new SQLiteConfig();
        config.setReadOnly(readOnly);
        config.setBusyTimeout(5000);
        config.setTransactionMode(readOnly ? SQLiteConfig.TransactionMode.DEFERRED : SQLiteConfig.TransactionMode.IMMEDIATE);
        var connection = DriverManager.getConnection("jdbc:sqlite:" + path.toUri().toASCIIString(),
                config.toProperties());
        try {
            int application = pragma(connection, "application_id");
            int version = pragma(connection, "user_version");
            if (!readOnly && !exists && application == 0 && version == 0) {
                upgrade(connection);
            } else if (application != APPLICATION_ID) {
                throw new SQLException("Die vorhandene Datei ist keine Archiver-Datenbank.");
            } else if (version >= 1 && version < VERSION && !readOnly) {
                upgrade(connection);
            } else if (version < 1 || version > VERSION) {
                throw new SQLException("Die Version der Archiver-Datenbank wird nicht unterstützt.");
            }
            return connection;
        } catch (SQLException e) {
            try {
                connection.close();
            } catch (SQLException failure) {
                e.addSuppressed(failure);
            }
            throw e;
        }
    }

    /**
     * Reads the document rows retained in the archive catalog.
     *
     * @param connection open connection used by the operation
     * @return the document rows retained in the archive catalog
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Map<String, Row> entries(Connection connection) throws SQLException {
        var result = new LinkedHashMap<String, Row>();
        var select = pragma(connection, "user_version") == 1
                ? "SELECT path, path, NULL, first_seen, allowed, 0, '[]', NULL, NULL FROM entries"
                : """
                    SELECT id, path, digest, first_seen, allowed, retired, tags, position, position_to_resolve
                    FROM entries
                    """;
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(select)) {
            while (rows.next()) {
                var row = row(rows);
                result.put(row.id(), row);
            }
        }
        return result;
    }

    /**
     * Looks up the catalog row with the requested document identity.
     *
     * @param connection open connection used by the operation
     * @param id identifier used to look up the corresponding record
     * @return row containing the resolved archive metadata
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Row find(Connection connection, String id) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT id, path, digest, first_seen, allowed, retired, tags, position, position_to_resolve
                FROM entries WHERE id = ?
                """)) {
            query.setString(1, id);
            try (var rows = query.executeQuery()) {
                return rows.next() ? row(rows) : null;
            }
        }
    }

    /**
     * Includes pending identities, using the path index rather than reading the entire catalog.
     *
     * @param connection open connection used by the operation
     * @param paths paths involved in the operation
     * @return the resulting entries keyed for lookup
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Map<String, Row> entriesAt(Connection connection, List<String> paths) throws SQLException {
        var result = new LinkedHashMap<String, Row>();
        try (var query = connection.prepareStatement("""
                SELECT id,path,digest,first_seen,allowed,retired,tags,position,position_to_resolve
                FROM entries WHERE path=? OR (path>=? AND path<?)
                """)) {
            for (String path : paths) {
                bindPath(query, 1, path);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        var row = row(rows);
                        result.put(row.id(), row);
                    }
                }
            }
        }
        return result;
    }

    /**
     * Binds a portable path to the SQL statement.
     *
     * @param query search expression or prepared query
     * @param start initial offset or reader location
     * @param path location of the file or archive entry
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void bindPath(java.sql.PreparedStatement query, int start, String path) throws SQLException {
        query.setString(start, path);
        query.setString(start + 1, path + "/");
        query.setString(start + 2, path + "0");
    }

    /**
     * Removes cached folder records under the selected path.
     *
     * @param connection open connection used by the operation
     * @param paths paths involved in the operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void removeFolders(Connection connection, List<String> paths) throws SQLException {
        try (var delete = connection.prepareStatement("DELETE FROM catalog_folders WHERE path=? OR (path>=? AND path<?)")) {
            for (String path : paths) {
                bindPath(delete, 1, path);
                delete.addBatch();
            }
            delete.executeBatch();
        }
    }

    /**
     * Writes the current folder inventory to the catalog.
     *
     * @param connection open connection used by the operation
     * @param folders folder names or records in the current scope
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void saveFolders(Connection connection, List<LocalArchive.Folder> folders) throws SQLException {
        saveFolders(connection, folders, false);
    }

    /**
     * Adds folder records absent from the stored inventory.
     *
     * @param connection open connection used by the operation
     * @param folders folder names or records in the current scope
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void saveMissingFolders(Connection connection, List<LocalArchive.Folder> folders) throws SQLException {
        saveFolders(connection, folders, true);
    }

    /**
     * Writes the current folder inventory to the catalog.
     *
     * @param connection open connection used by the operation
     * @param folders folder names or records in the current scope
     * @param onlyMissing whether existing entries must be retained
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void saveFolders(Connection connection, List<LocalArchive.Folder> folders, boolean onlyMissing)
            throws SQLException {
        String conflict = onlyMissing ? "DO NOTHING" : "DO UPDATE SET parent=excluded.parent,name=excluded.name,rules=excluded.rules";
        try (var save = connection.prepareStatement("INSERT INTO catalog_folders VALUES (?,?,?,?) ON CONFLICT(path) " + conflict)) {
            for (var folder : folders) {
                save.setString(1, folder.path());
                save.setString(2, folder.parent());
                save.setString(3, folder.name());
                save.setString(4, JSON.toJson(folder.rules()));
                save.addBatch();
            }
            save.executeBatch();
        }
    }

    /**
     * Loads the saved folder inventory from the catalog.
     *
     * @param connection open connection used by the operation
     * @return the saved folder inventory from the catalog
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static List<LocalArchive.Folder> folders(Connection connection) throws SQLException {
        var result = new ArrayList<LocalArchive.Folder>();
        if (pragma(connection, "user_version") < 5) return result;
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                SELECT path,parent,name,rules FROM catalog_folders ORDER BY length(path),path
                """)) {
            while (rows.next()) {
                result.add(new LocalArchive.Folder(rows.getString(1), rows.getString(2), rows.getString(3),
                        JSON.fromJson(rows.getString(4), FolderRules.class)));
            }
        }
        return result;
    }

    /**
     * Populates cached folder metadata from the current folder observations.
     *
     * @param connection open connection used by the operation
     * @param folders folder names or records in the current scope
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void cacheFolders(Connection connection, List<LocalArchive.Folder> folders) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("DELETE FROM catalog_folders");
        }
        try (var save = connection.prepareStatement("INSERT INTO catalog_folders VALUES (?,?,?,?)")) {
            for (var folder : folders) {
                save.setString(1, folder.path());
                save.setString(2, folder.parent());
                save.setString(3, folder.name());
                save.setString(4, JSON.toJson(folder.rules()));
                save.addBatch();
            }
            save.executeBatch();
        }
    }

    /**
     * Persists the reader anchor associated with a document identity.
     *
     * @param connection open connection used by the operation
     * @param id identifier used to look up the corresponding record
     * @param position reader location or index within the current sequence
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void writePosition(Connection connection, String id, String position) throws SQLException {
        try (var update = connection.prepareStatement(
                "UPDATE entries SET position = ?, position_to_resolve = NULL WHERE id = ?")) {
            update.setString(1, position);
            update.setString(2, id);
            update.executeUpdate();
        }
    }

    /**
     * Decodes the current SQLite result row as a catalog entry.
     *
     * @param rows rows in the order supplied by the caller
     * @return the current SQLite result row as a catalog entry
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static Row row(java.sql.ResultSet rows) throws SQLException {
        long time = rows.getLong(4);
        var seen = rows.wasNull() ? null : Instant.ofEpochMilli(time);
        return new Row(rows.getString(1), rows.getString(2), rows.getString(3), seen,
                rows.getBoolean(5), rows.getBoolean(6), JSON.fromJson(rows.getString(7), TAGS),
                rows.getString(8), rows.getString(9));
    }

    /**
     * Resolves when the archived mail was first recorded.
     *
     * @param connection open connection used by the operation
     * @param entries document or message entries in the current scope
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void mailFirstSeen(Connection connection, Map<String, Row> entries) throws SQLException {
        try (var sql = connection.createStatement();
                var table = sql.executeQuery("SELECT 1 FROM sqlite_schema WHERE name='observed_file' AND type='table'")) {
            if (!table.next()) {
                return;
            }
        }
        var active = new HashMap<String, Row>();
        for (var row : entries.values()) {
            if (!row.retired() && row.digest() != null) {
                active.put(row.path(), row);
            }
        }
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                SELECT a.root || '/' || o.path, o.hash, o.first_seen
                FROM observed_file o JOIN accounts a ON a.id=o.owner
                """)) {
            while (rows.next()) {
                var row = active.get(rows.getString(1));
                if (row == null || !row.digest().equals(rows.getString(2))) {
                    continue;
                }
                var recorded = Instant.ofEpochSecond(rows.getLong(3));
                if (!rows.wasNull() && recorded.isBefore(row.firstSeen())) {
                    var earlier = new Row(row.id(), row.path(), row.digest(), recorded, row.allowed(),
                            false, row.tags(), row.position(), row.positionToResolve());
                    active.put(earlier.path(), earlier);
                    entries.put(earlier.id(), earlier);
                }
            }
        }
    }

    /**
     * Writes the reconciled identities and current observations to the catalog.
     *
     * @param connection open connection used by the operation
     * @param before catalog entries indexed by path before applying the relocation
     * @param after catalog entries indexed by path after applying the relocation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void reconcile(Connection connection, Map<String, Row> before, Map<String, Row> after)
            throws SQLException {
        try (var delete = connection.prepareStatement("DELETE FROM entries WHERE id = ?")) {
            for (var id : before.keySet()) {
                if (!after.containsKey(id)) {
                    delete.setString(1, id);
                    delete.addBatch();
                }
            }
            delete.executeBatch();
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO entries(id, path, digest, first_seen, allowed, retired, tags, position, position_to_resolve)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET path=excluded.path, digest=excluded.digest,
                    first_seen=excluded.first_seen, allowed=excluded.allowed, retired=excluded.retired, tags=excluded.tags,
                    position=excluded.position, position_to_resolve=excluded.position_to_resolve
                """)) {
            // Free the active path of a replaced entry before writing its successor.
            for (boolean retired : new boolean[]{true, false}) {
                for (var row : after.values()) {
                    if (row.retired() != retired || row.equals(before.get(row.id()))) {
                        continue;
                    }
                    statement.setString(1, row.id());
                    statement.setString(2, row.path());
                    statement.setString(3, row.digest());
                    statement.setLong(4, row.firstSeen().toEpochMilli());
                    statement.setBoolean(5, row.allowed());
                    statement.setBoolean(6, row.retired());
                    statement.setString(7, JSON.toJson(row.tags()));
                    statement.setString(8, row.position());
                    statement.setString(9, row.positionToResolve());
                    statement.addBatch();
                }
                statement.executeBatch();
            }
        }
    }

    /**
     * Reads the grid presentation profiles saved with this archive.
     *
     * @param db database connection or fixture catalog
     * @return the grid presentation profiles saved with this archive
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static JsonObject displayProfiles(Connection db) throws SQLException {
        if (!hasTable(db, "display_profiles")) return null;
        try (var query = db.createStatement();
             var rows = query.executeQuery("SELECT configuration FROM display_profiles WHERE id=1")) {
            return rows.next() ? JSON.fromJson(rows.getString(1), JsonObject.class) : null;
        }
    }

    /**
     * Persists changes to the named grid layouts stored with the archive.
     *
     * @param db database connection or fixture catalog
     * @param configuration persisted connection or display configuration
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void saveDisplayProfiles(Connection db, JsonObject configuration) throws SQLException {
        try (var update = db.prepareStatement("""
                INSERT INTO display_profiles(id,configuration) VALUES (1,?)
                ON CONFLICT(id) DO UPDATE SET configuration=excluded.configuration
                """)) {
            update.setString(1, JSON.toJson(configuration));
            update.executeUpdate();
        }
    }

    /**
     * Migrates the existing archive schema to the version used by this application.
     *
     * @param connection open connection used by the operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void upgrade(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            int version = pragma(connection, "user_version");
            if (version == VERSION) {
                connection.setAutoCommit(true);
                return;
            }
            if (version == 1) {
                statement.execute("ALTER TABLE entries RENAME TO previous_entries");
            }
            if (version < 2) {
                statement.execute("""
                    CREATE TABLE entries (
                        id TEXT PRIMARY KEY NOT NULL,
                        path TEXT NOT NULL,
                        digest TEXT,
                        first_seen INTEGER NOT NULL,
                        allowed INTEGER NOT NULL CHECK (allowed IN (0, 1)),
                        retired INTEGER NOT NULL CHECK (retired IN (0, 1)),
                        tags TEXT NOT NULL,
                        position TEXT,
                        position_to_resolve TEXT
                    )
                    """);
                statement.execute("CREATE UNIQUE INDEX active_path ON entries(path) WHERE retired = 0");
            }
            if (version == 1) {
                statement.execute("""
                        INSERT INTO entries(id, path, first_seen, allowed, retired, tags)
                        SELECT lower(hex(randomblob(16))), path, first_seen, allowed, 0, '[]' FROM previous_entries
                        """);
                statement.execute("DROP TABLE previous_entries");
            }
            DocumentIndex.create(connection);
            TrashStore.create(connection);
            statement.execute("CREATE INDEX IF NOT EXISTS entries_path ON entries(path)");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS catalog_folders (
                        path TEXT PRIMARY KEY NOT NULL, parent TEXT, name TEXT NOT NULL, rules TEXT NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS display_profiles (
                        id INTEGER PRIMARY KEY CHECK (id=1), configuration TEXT NOT NULL
                    )
                    """);
            statement.execute("DROP TABLE IF EXISTS legacy_mail_imports");
            statement.execute("PRAGMA application_id = " + APPLICATION_ID);
            statement.execute("PRAGMA user_version = " + VERSION);
            connection.commit();
        }
        connection.setAutoCommit(true);
    }

    /**
     * Tests for a named table in the SQLite schema.
     *
     * @param db database connection or fixture catalog
     * @param name name used to register, select or present the item
     * @return true when the catalog contains the named table
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static boolean hasTable(Connection db, String name) throws SQLException {
        try (var query = db.prepareStatement("SELECT 1 FROM sqlite_schema WHERE type='table' AND name=?")) {
            query.setString(1, name);
            try (var rows = query.executeQuery()) { return rows.next(); }
        }
    }

    /**
     * Reads an integer SQLite pragma from the open connection.
     *
     * @param connection open connection used by the operation
     * @param name name used to register, select or present the item
     * @return an integer SQLite pragma from the open connection
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static int pragma(Connection connection, String name) throws SQLException {
        try (var statement = connection.createStatement();
                var value = statement.executeQuery("PRAGMA " + name)) {
            if (!value.next()) {
                throw new SQLException("SQLite-Einstellung fehlt: " + name);
            }
            return value.getInt(1);
        }
    }

    /** Restricts construction to the static operations on this type. */
    private ArchiveCatalog() {}
}
