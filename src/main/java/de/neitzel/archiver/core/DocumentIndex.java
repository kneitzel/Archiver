package de.neitzel.archiver.core;

import de.neitzel.archiver.document.DocumentContent;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class DocumentIndex {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private record Indexed(String stamp, String name, String status) {}

    static void create(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS indexed_documents (
                        id TEXT PRIMARY KEY NOT NULL, stamp TEXT NOT NULL, name TEXT NOT NULL, status TEXT NOT NULL
                    )
                    """);
            sql.execute("""
                    CREATE VIRTUAL TABLE IF NOT EXISTS document_text USING fts5(
                        id UNINDEXED, unit UNINDEXED, block UNINDEXED, label UNINDEXED, body,
                        tokenize = 'unicode61 remove_diacritics 2'
                    )
                    """);
        }
    }

    static void clear(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.executeUpdate("DELETE FROM document_text");
            sql.executeUpdate("DELETE FROM indexed_documents");
        }
    }

    static Map<String, String> refresh(Connection connection, Path root, List<LocalArchive.Entry> entries)
            throws SQLException {
        var indexed = new HashMap<String, Indexed>();
        try (var sql = connection.createStatement(); var rows = sql.executeQuery(
                "SELECT id, stamp, name, status FROM indexed_documents")) {
            while (rows.next()) {
                indexed.put(rows.getString(1), new Indexed(rows.getString(2), rows.getString(3), rows.getString(4)));
            }
        }
        var statuses = new HashMap<String, String>();
        try (var remove = connection.prepareStatement("DELETE FROM document_text WHERE id = ?");
                var forget = connection.prepareStatement("DELETE FROM indexed_documents WHERE id = ?");
                var insert = connection.prepareStatement(
                        "INSERT INTO document_text(id,unit,block,label,body) VALUES (?,?,?,?,?)");
                var remember = connection.prepareStatement("""
                        INSERT INTO indexed_documents(id,stamp,name,status) VALUES (?,?,?,?)
                        ON CONFLICT(id) DO UPDATE SET stamp=excluded.stamp,name=excluded.name,status=excluded.status
                        """)) {
            var live = new HashSet<String>();
            for (var entry : entries) {
                live.add(entry.id());
                String stamp = entry.digest() == null ? "" : entry.digest();
                var old = indexed.get(entry.id());
                if (old != null && old.stamp().equals(stamp) && old.name().equals(entry.name())) {
                    statuses.put(entry.id(), old.status());
                    continue;
                }
                var path = root.resolve(entry.path());
                var extracted = stamp.isEmpty() ? DocumentContent.Indexed.unavailable("Datei nicht lesbar")
                        : DocumentContent.read(path, entry.extension());
                if (!stamp.isEmpty() && DocumentContent.supported(entry.extension()) && !sameContent(path, stamp)) {
                    extracted = DocumentContent.Indexed.unavailable("Datei wurde während der Indizierung geändert");
                    stamp = "retry:" + stamp;
                }
                if (old != null) {
                    remove.setString(1, entry.id());
                    remove.executeUpdate();
                }
                add(insert, entry.id(), -1, -1, "", entry.name() + "\n" + extracted.text());
                for (var fragment : extracted.fragments()) {
                    add(insert, entry.id(), fragment.unit(), fragment.block(), fragment.label(), fragment.text());
                }
                insert.executeBatch();
                remember.setString(1, entry.id());
                remember.setString(2, stamp);
                remember.setString(3, entry.name());
                remember.setString(4, extracted.status());
                remember.executeUpdate();
                statuses.put(entry.id(), extracted.status());
            }
            for (String id : indexed.keySet()) {
                if (!live.contains(id)) {
                    remove.setString(1, id);
                    remove.executeUpdate();
                    forget.setString(1, id);
                    forget.executeUpdate();
                }
            }
        }
        return statuses;
    }

    private static boolean sameContent(Path path, String expected) {
        try {
            return expected.equals(DocumentIdentity.digest(path));
        } catch (IOException e) {
            return false;
        }
    }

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

    private static void add(java.sql.PreparedStatement insert, String id, int unit, int block,
                            String label, String body) throws SQLException {
        insert.setString(1, id);
        insert.setInt(2, unit);
        insert.setInt(3, block);
        insert.setString(4, label);
        insert.setString(5, body);
        insert.addBatch();
    }

    private static String singleLine(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    private DocumentIndex() {}
}
