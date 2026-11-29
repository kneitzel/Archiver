package de.neitzel.archiver.core;

import com.google.gson.Gson;
import de.neitzel.archiver.document.DocumentContent;
import de.neitzel.archiver.document.DocumentMetadata;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Indexes document metadata and searchable passages and maps matches back to document locations. */
final class DocumentIndex {
    /** Compiled pattern for matching word in document index. */
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    /** JSON codec used for the persisted or exchanged archive data. */
    private static final Gson JSON = new Gson();
    /**
     * Status and descriptive fields cached for one indexed document.
     *
     * @param status processing outcome shown to the caller or view
     * @param subject subject extracted from the message headers
     * @param metadata extracted descriptive attributes for the document
     */
    record Info(String status, String subject, DocumentMetadata metadata) {}

    /**
     * Cached identity of indexed file content and its associated descriptive metadata.
     *
     * @param stamp file size and modification time used for change detection
     * @param name name used to register, select or present the item
     * @param info cached metadata and extraction status
     */
    private record Indexed(String stamp, String name, Info info) {}

    /**
     * Initializes or upgrades the derived document index tables.
     *
     * @param connection open connection used by the operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void create(Connection connection) throws SQLException {
        boolean hasRows = ArchiveCatalog.hasTable(connection, "document_rows");
        try (var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS indexed_documents (
                        id TEXT PRIMARY KEY NOT NULL, stamp TEXT NOT NULL, name TEXT NOT NULL, status TEXT NOT NULL,
                        subject TEXT, metadata TEXT
                    )
                    """);
            var columns = indexColumns(connection);
            if (!columns.contains("subject")) sql.execute("ALTER TABLE indexed_documents ADD COLUMN subject TEXT");
            if (!columns.contains("metadata")) sql.execute("ALTER TABLE indexed_documents ADD COLUMN metadata TEXT");
            sql.execute("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS document_text USING fts5(
                        id UNINDEXED, unit UNINDEXED, block UNINDEXED, label UNINDEXED, body,
                        tokenize = 'unicode61 remove_diacritics 2'
                    )
                    """);
            sql.execute("CREATE TABLE IF NOT EXISTS document_rows(text_rowid INTEGER PRIMARY KEY, id TEXT NOT NULL)");
            sql.execute("CREATE INDEX IF NOT EXISTS document_rows_id ON document_rows(id)");
            if (!hasRows) sql.executeUpdate("INSERT INTO document_rows SELECT rowid,id FROM document_text");
        }
    }

    /**
     * Clears derived document search data for rebuilding.
     *
     * @param connection open connection used by the operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void clear(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("DELETE FROM document_text");
            sql.executeUpdate("DELETE FROM document_rows");
            sql.executeUpdate("DELETE FROM indexed_documents");
        }
    }

    /**
     * Refreshes extracted passages and metadata against the current file inventory.
     *
     * @param connection open connection used by the operation
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param entries document or message entries in the current scope
     * @param progress progress updates retained for the current mail operation
     * @return the resulting entries keyed for lookup
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Map<String, Info> refresh(Connection connection, Path root, List<LocalArchive.Entry> entries,
                                     Consumer<String> progress)
            throws SQLException {
        return refresh(connection, root, entries, progress, true);
    }

    /**
     * Extracts and stores searchable content for a newly observed document.
     *
     * @param connection open connection used by the operation
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param entries document or message entries in the current scope
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void indexNew(Connection connection, Path root, List<LocalArchive.Entry> entries) throws SQLException {
        if (!entries.isEmpty()) refresh(connection, root, entries, unused -> {}, false);
    }

    /**
     * Refreshes extracted passages and metadata against the current file inventory.
     *
     * @param connection open connection used by the operation
     * @param root directory that bounds the archive or fixture filesystem operation
     * @param entries document or message entries in the current scope
     * @param progress progress updates retained for the current mail operation
     * @param complete whether observations cover the complete requested scope
     * @return statuses
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static Map<String, Info> refresh(Connection connection, Path root, List<LocalArchive.Entry> entries,
                                            Consumer<String> progress, boolean complete) throws SQLException {
        var indexed = new HashMap<String, Indexed>();
        if (complete) try (var sql = connection.createStatement(); var rows = sql.executeQuery(
                "SELECT id, stamp, name, status, subject, metadata FROM indexed_documents")) {
            while (rows.next()) {
                indexed.put(rows.getString(1), new Indexed(rows.getString(2), rows.getString(3),
                        new Info(rows.getString(4), rows.getString(5), decode(rows.getString(6)))));
            }
        }
        var statuses = new HashMap<String, Info>();
        var stale = new HashSet<>(indexed.keySet());
        for (var entry : entries) {
            if (unchanged(indexed.get(entry.id()), entry)) stale.remove(entry.id());
        }
        progress.accept("Volltextindex abgleichen …");
        removeStale(connection, stale);
        long rowid;
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT coalesce(max(text_rowid),0) FROM document_rows")) {
            rowid = rows.getLong(1);
        }
        try (var backfill = connection.prepareStatement("UPDATE indexed_documents SET subject=?, metadata=? WHERE id=?");
                var insert = connection.prepareStatement(
                        "INSERT INTO document_text(rowid,id,unit,block,label,body) VALUES (?,?,?,?,?,?)");
                var lookup = connection.prepareStatement("INSERT INTO document_rows(text_rowid,id) VALUES (?,?)");
                var remember = connection.prepareStatement("""
                        INSERT INTO indexed_documents(id,stamp,name,status,subject,metadata) VALUES (?,?,?,?,?,?)
                        ON CONFLICT(id) DO UPDATE SET stamp=excluded.stamp,name=excluded.name,
                            status=excluded.status,subject=excluded.subject,metadata=excluded.metadata
                        """)) {
            int checked = 0;
            for (var entry : entries) {
                if (checked % 50 == 0) {
                    progress.accept("Volltextindex prüfen · " + checked + " / " + entries.size() + " Dateien");
                }
                checked++;
                String stamp = entry.digest() == null ? "" : entry.digest();
                var old = indexed.get(entry.id());
                if (unchanged(old, entry)) {
                    var info = old.info();
                    if (hasMetadata(entry.extension()) && (info.metadata() == null
                            || (entry.extension().equals("eml") && info.subject() == null))) {
                        var path = root.resolve(entry.path());
                        var fields = stamp.isEmpty() ? DocumentContent.Fields.EMPTY : DocumentContent.fields(path, entry.extension());
                        if (stamp.isEmpty() || sameContent(path, stamp)) {
                            backfill.setString(1, fields.subject());
                            backfill.setString(2, JSON.toJson(fields.metadata()));
                            backfill.setString(3, entry.id());
                            backfill.executeUpdate();
                            info = new Info(info.status(), fields.subject(), fields.metadata());
                        }
                    }
                    statuses.put(entry.id(), info);
                    continue;
                }
                var path = root.resolve(entry.path());
                var extracted = stamp.isEmpty() ? DocumentContent.Indexed.unavailable("Datei nicht lesbar")
                        : DocumentContent.read(path, entry.extension());
                if (!stamp.isEmpty() && DocumentContent.supported(entry.extension()) && !sameContent(path, stamp)) {
                    extracted = DocumentContent.Indexed.unavailable("Datei wurde während der Indizierung geändert");
                    stamp = "retry:" + stamp;
                }
                add(insert, lookup, ++rowid, entry.id(), -1, -1, "", entry.name() + "\n" + extracted.text());
                for (var fragment : extracted.fragments()) {
                    add(insert, lookup, ++rowid, entry.id(), fragment.unit(), fragment.block(), fragment.label(), fragment.text());
                }
                insert.executeBatch();
                lookup.executeBatch();
                remember.setString(1, entry.id());
                remember.setString(2, stamp);
                remember.setString(3, entry.name());
                remember.setString(4, extracted.status());
                var fields = extracted.fields();
                remember.setString(5, fields.subject());
                remember.setString(6, hasMetadata(entry.extension()) ? JSON.toJson(fields.metadata()) : null);
                remember.executeUpdate();
                statuses.put(entry.id(), new Info(extracted.status(), fields.subject(), fields.metadata()));
            }
        }
        return statuses;
    }

    /**
     * Tests whether the saved index fingerprint can be reused.
     *
     * @param old previously stored fingerprint and metadata for this document
     * @param entry archive entry to inspect or modify
     * @return true when the saved index fingerprint can be reused
     */
    private static boolean unchanged(Indexed old, LocalArchive.Entry entry) {
        String stamp = entry.digest() == null ? "" : entry.digest();
        return old != null && old.stamp().equals(stamp) && old.name().equals(entry.name());
    }

    /**
     * Drops derived index rows whose source documents disappeared.
     *
     * @param connection open connection used by the operation
     * @param stale previous observation that requires revalidation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void removeStale(Connection connection, Set<String> stale) throws SQLException {
        if (stale.isEmpty()) return;
        try (var sql = connection.createStatement()) {
            sql.execute("CREATE TEMP TABLE IF NOT EXISTS stale_documents (id TEXT PRIMARY KEY) WITHOUT ROWID");
            sql.execute("DELETE FROM stale_documents");
            try (var add = connection.prepareStatement("INSERT INTO stale_documents VALUES (?)")) {
                for (var id : stale) {
                    add.setString(1, id);
                    add.addBatch();
                }
                add.executeBatch();
            }
            sql.executeUpdate("DELETE FROM document_text WHERE rowid IN (SELECT text_rowid FROM document_rows WHERE id IN (SELECT id FROM stale_documents))");
            sql.executeUpdate("DELETE FROM document_rows WHERE id IN (SELECT id FROM stale_documents)");
            sql.executeUpdate("DELETE FROM indexed_documents WHERE id IN (SELECT id FROM stale_documents)");
        }
    }

    /**
     * Content and fragment locations are unchanged when an entry is renamed.
     *
     * @param connection open connection used by the operation
     * @param id identifier used to look up the corresponding record
     * @param name name used to register, select or present the item
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static void rename(Connection connection, String id, String name) throws SQLException {
        String previous;
        try (var query = connection.prepareStatement("SELECT name FROM indexed_documents WHERE id=?")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) {
                if (!row.next() || name.equals(row.getString(1))) return;
                previous = row.getString(1);
            }
        }
        try (var text = connection.prepareStatement("""
                UPDATE document_text SET body=? || substr(body,length(?) + 1)
                WHERE rowid IN (SELECT text_rowid FROM document_rows WHERE id=?) AND unit=-1
                """); var remember = connection.prepareStatement("UPDATE indexed_documents SET name=? WHERE id=?")) {
            text.setString(1, name);
            text.setString(2, previous);
            text.setString(3, id);
            text.executeUpdate();
            remember.setString(1, name);
            remember.setString(2, id);
            remember.executeUpdate();
        }
    }

    /**
     * Checks whether the indexed row has the stored metadata fields.
     *
     * @param extension filename extension used for format and policy checks
     * @return true when the cached metadata is available
     */
    private static boolean hasMetadata(String extension) {
        return extension.equals("eml") || extension.equals("epub");
    }

    /**
     * Deserializes the metadata cached for an indexed document.
     *
     * @param value value to apply or decode
     * @return the metadata cached for an indexed document
     */
    static DocumentMetadata decode(String value) {
        try {
            return JSON.fromJson(value, DocumentMetadata.class);
        } catch (com.google.gson.JsonParseException invalid) {
            return null;
        }
    }

    /**
     * Determines which metadata columns the stored index supplies.
     *
     * @param connection open connection used by the operation
     * @return ordered names or patterns considered by the operation
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Set<String> indexColumns(Connection connection) throws SQLException {
        var names = new HashSet<String>();
        try (var sql = connection.createStatement();
             var columns = sql.executeQuery("SELECT name FROM pragma_table_info('indexed_documents')")) {
            while (columns.next()) names.add(columns.getString(1));
        }
        return names;
    }

    /**
     * Reads cached status and metadata for an indexed entry.
     *
     * @param connection open connection used by the operation
     * @return the resulting entries keyed for lookup
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Map<String, Info> cachedInfo(Connection connection) throws SQLException {
        var result = new HashMap<String, Info>();
        var names = indexColumns(connection);
        if (!names.contains("status")) return result;
        String subject = names.contains("subject") ? "subject" : "NULL";
        String metadata = names.contains("metadata") ? "metadata" : "NULL";
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT id,status," + subject + "," + metadata + " FROM indexed_documents")) {
            while (rows.next()) result.put(rows.getString(1),
                    new Info(rows.getString(2), rows.getString(3), decode(rows.getString(4))));
        }
        return result;
    }

    /**
     * Compares stored and observed content signatures.
     *
     * @param path location of the file or archive entry
     * @param expected expected state or content used for verification
     * @return true if the observed contents still match the stored reference
     */
    private static boolean sameContent(Path path, String expected) {
        try {
            return expected.equals(DocumentIdentity.digest(path));
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Maps tokenized search input to matching document passages.
     *
     * @param connection open connection used by the operation
     * @param text text to parse, index or display
     * @return the resulting entries keyed for lookup
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    static Map<String, SearchResult> search(Connection connection, String text) throws SQLException {
        List<String> words = WORD.matcher(text).results().map(match -> "\"" + match.group() + "\"*")
                .distinct().limit(64).toList();
        if (words.isEmpty()) {
            return Map.of();
        }

        var snippets = new HashMap<String, String>();
        try (var select = connection.prepareStatement("""
                SELECT id, snippet(document_text,4,'','',' … ',16)
                FROM document_text WHERE document_text MATCH ? AND unit = -1
                """)) {
            select.setString(1, String.join(" AND ", words));
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    snippets.put(rows.getString(1), singleLine(rows.getString(2)));
                }
            }
        }
        if (snippets.isEmpty()) {
            return Map.of();
        }
        var places = new HashMap<String, List<SearchResult.Place>>();
        try (var select = connection.prepareStatement("""
                SELECT id, unit, block, label, snippet(document_text,4,'','',' … ',16)
                FROM document_text WHERE document_text MATCH ? AND unit >= 0 ORDER BY unit, block
                """)) {
            select.setString(1, String.join(" OR ", words));
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getString(1);
                    if (snippets.containsKey(id)) {
                        places.computeIfAbsent(id, ignored -> new ArrayList<>()).add(new SearchResult.Place(
                                rows.getInt(2), rows.getInt(3), rows.getString(4), singleLine(rows.getString(5))));
                    }
                }
            }
        }
        return snippets.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey,
                doc -> new SearchResult(doc.getValue(), List.copyOf(places.getOrDefault(doc.getKey(), List.of())))));
    }

    /**
     * Inserts an indexed passage and associates its full-text row with the document location.
     *
     * @param insert prepared statement used to add an index row
     * @param lookup statement or function used to resolve an identifier
     * @param rowid SQLite identifier linking extracted passages to their document row
     * @param id identifier used to look up the corresponding record
     * @param unit reader unit containing the saved location
     * @param block position within the indexed unit of the document
     * @param label human-readable label presented in the interface
     * @param body content used to build the message, request or document
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private static void add(java.sql.PreparedStatement insert, java.sql.PreparedStatement lookup, long rowid,
                            String id, int unit, int block,
                            String label, String body) throws SQLException {
        insert.setLong(1, rowid);
        insert.setString(2, id);
        insert.setInt(3, unit);
        insert.setInt(4, block);
        insert.setString(5, label);
        insert.setString(6, body);
        insert.addBatch();
        lookup.setLong(1, rowid);
        lookup.setString(2, id);
        lookup.addBatch();
    }

    /**
     * Normalizes a passage to a single line for a result excerpt.
     *
     * @param text text to parse, index or display
     * @return excerpt with embedded line breaks normalized for display
     */
    private static String singleLine(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    /** Restricts construction to the static operations on this type. */
    private DocumentIndex() {}
}
