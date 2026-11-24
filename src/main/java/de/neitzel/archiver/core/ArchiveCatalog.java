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

final class ArchiveCatalog {
    private static final int APPLICATION_ID = 0x41524348;
    private static final int VERSION = 9;
    private static final Gson JSON = new Gson();
    private static final TypeToken<List<String>> TAGS = new TypeToken<>() {};

    record Row(String id, String path, String digest, Instant firstSeen, boolean allowed,
               boolean retired, List<String> tags, String position, String positionToResolve) {
        Row {
            tags = List.copyOf(tags);
        }

        Row observedAt(String path, String digest, boolean allowed) {
            return new Row(id, path, digest, firstSeen, allowed, false, tags, position, positionToResolve);
        }

        Row retiredCopy() {
            return new Row(id, path, digest, firstSeen, allowed, true, tags, position, positionToResolve);
        }

        Row metadata(List<String> tags, String position, String positionToResolve) {
            return new Row(id, path, digest, firstSeen, allowed, retired, tags, position, positionToResolve);
        }

        Row detach() {
            return new Row(UUID.randomUUID().toString(), path, digest, firstSeen, allowed, true,
                    tags, position, positionToResolve);
        }
    }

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

    /** Includes pending identities, using the path index rather than reading the entire catalog. */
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

    static void bindPath(java.sql.PreparedStatement query, int start, String path) throws SQLException {
        query.setString(start, path);
        query.setString(start + 1, path + "/");
        query.setString(start + 2, path + "0");
    }

    static void removeFolders(Connection connection, List<String> paths) throws SQLException {
        try (var delete = connection.prepareStatement("DELETE FROM catalog_folders WHERE path=? OR (path>=? AND path<?)")) {
            for (String path : paths) {
                bindPath(delete, 1, path);
                delete.addBatch();
            }
            delete.executeBatch();
        }
    }

    static void saveFolders(Connection connection, List<LocalArchive.Folder> folders) throws SQLException {
        saveFolders(connection, folders, false);
    }

    static void saveMissingFolders(Connection connection, List<LocalArchive.Folder> folders) throws SQLException {
        saveFolders(connection, folders, true);
    }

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

    static void writePosition(Connection connection, String id, String position) throws SQLException {
        try (var update = connection.prepareStatement(
                "UPDATE entries SET position = ?, position_to_resolve = NULL WHERE id = ?")) {
            update.setString(1, position);
            update.setString(2, id);
            update.executeUpdate();
        }
    }

    private static Row row(java.sql.ResultSet rows) throws SQLException {
        long time = rows.getLong(4);
        var seen = rows.wasNull() ? null : Instant.ofEpochMilli(time);
        return new Row(rows.getString(1), rows.getString(2), rows.getString(3), seen,
                rows.getBoolean(5), rows.getBoolean(6), JSON.fromJson(rows.getString(7), TAGS),
                rows.getString(8), rows.getString(9));
    }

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

    static JsonObject displayProfiles(Connection db) throws SQLException {
        if (!hasTable(db, "display_profiles")) return null;
        try (var query = db.createStatement();
             var rows = query.executeQuery("SELECT configuration FROM display_profiles WHERE id=1")) {
            return rows.next() ? JSON.fromJson(rows.getString(1), JsonObject.class) : null;
        }
    }

    static void saveDisplayProfiles(Connection db, JsonObject configuration) throws SQLException {
        try (var update = db.prepareStatement("""
                INSERT INTO display_profiles(id,configuration) VALUES (1,?)
                ON CONFLICT(id) DO UPDATE SET configuration=excluded.configuration
                """)) {
            update.setString(1, JSON.toJson(configuration));
            update.executeUpdate();
        }
    }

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

    static boolean hasTable(Connection db, String name) throws SQLException {
        try (var query = db.prepareStatement("SELECT 1 FROM sqlite_schema WHERE type='table' AND name=?")) {
            query.setString(1, name);
            try (var rows = query.executeQuery()) { return rows.next(); }
        }
    }

    private static int pragma(Connection connection, String name) throws SQLException {
        try (var statement = connection.createStatement();
                var value = statement.executeQuery("PRAGMA " + name)) {
            if (!value.next()) {
                throw new SQLException("SQLite-Einstellung fehlt: " + name);
            }
            return value.getInt(1);
        }
    }

    private ArchiveCatalog() {}
}
