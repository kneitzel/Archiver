package de.neitzel.archiver.archive;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

final class MailMigration {
    private static final long MAIL_APPLICATION = 0x4d41494c;
    private static final byte[] SQLITE_HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern DURATION = Pattern.compile("(\\d+(?:\\.\\d+)?|\\.\\d+)(ns|µs|μs|us|ms|s|m|h)");
    private static final Map<String, BigDecimal> SECONDS = Map.of(
            "ns", new BigDecimal("0.000000001"), "µs", new BigDecimal("0.000001"),
            "μs", new BigDecimal("0.000001"), "us", new BigDecimal("0.000001"),
            "ms", new BigDecimal("0.001"), "s", BigDecimal.ONE,
            "m", BigDecimal.valueOf(60), "h", BigDecimal.valueOf(3600));

    record Folder(Path eml, String name, ArchiveDatabase.Profile profile, Path synchronization,
                  String accountKey, Path searchIndex) {}

    static Folder folder(Path directory) throws IOException {
        Path path = directory.toRealPath();
        if (!Files.isDirectory(path)) {
            throw new IOException("Bitte einen EML-Ordner auswählen.");
        }
        var config = path.resolve("config.yml");
        var eml = path.resolve("eml");
        if (!Files.isRegularFile(config, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(eml, LinkOption.NOFOLLOW_LINKS)) {
            return new Folder(path, path.getFileName().toString(), null, null, "", null);
        }
        try {
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setCodePointLimit(100_000);
            Object content;
            try (var stream = Files.newInputStream(config, LinkOption.NOFOLLOW_LINKS)) {
                content = new Yaml(new SafeConstructor(options)).load(stream);
            }
            if (!(content instanceof Map<?, ?> values)) {
                throw new IllegalArgumentException();
            }
            String name = value(values, "name");
            String account = value(values, "account");
            String host = value(values, "host");
            String user = value(values, "username");
            ArchiveDatabase.Profile profile = null;
            if (!host.isBlank() || !user.isBlank()) {
                boolean tls = !Boolean.FALSE.equals(values.get("tls"));
                var security = tls ? ImapImport.Security.TLS : ImapImport.Security.STARTTLS;
                String port = value(values, "port");
                var folders = values.get("folders") instanceof List<?> items
                        ? items.stream().map(String::valueOf).toList() : List.<String>of();
                profile = ArchiveDatabase.Profile.imap(new ImapImport.Settings(host,
                        port.isBlank() || port.equals("0") ? security.defaultPort() : Integer.parseInt(port),
                        security, user, folders, days(value(values, "retention"))));
            }
            return new Folder(eml, name.isBlank() ? (account.isBlank() ? path.getFileName().toString() : account) : name,
                    profile, path.resolve("database.db"), account.isBlank() ? user : account,
                    path.resolve("database.search.db"));
        } catch (RuntimeException invalid) {
            // A legacy YAML parser error can contain literal credential values.
            throw new IOException("Die MailArchiv-Konfiguration ist ungültig oder enthält nicht unterstützte Werte.");
        }
    }

    static int days(String value) {
        String text = value.strip();
        if (text.isEmpty() || text.equals("0")) {
            return 0;
        }
        if (text.matches("[0-9]+d")) {
            return Integer.parseInt(text.substring(0, text.length() - 1));
        }
        var parts = DURATION.matcher(text);
        int end = 0;
        var seconds = BigDecimal.ZERO;
        while (parts.find()) {
            if (parts.start() != end) {
                throw new IllegalArgumentException("Ungültige Aufbewahrungsfrist.");
            }
            seconds = seconds.add(new BigDecimal(parts.group(1)).multiply(SECONDS.get(parts.group(2))));
            end = parts.end();
        }
        if (end != text.length()) {
            throw new IllegalArgumentException("Ungültige Aufbewahrungsfrist.");
        }
        return seconds.divide(BigDecimal.valueOf(86_400), 0, RoundingMode.CEILING).intValueExact();
    }

    static List<ArchiveDatabase.Account> accounts(Path source) throws IOException, SQLException {
        try (var db = openLegacy(source); var sql = db.createStatement();
             var rows = sql.executeQuery("SELECT id,name,root FROM accounts ORDER BY id")) {
            var result = new ArrayList<ArchiveDatabase.Account>();
            while (rows.next()) {
                result.add(new ArchiveDatabase.Account(rows.getLong(1), rows.getString(2), Path.of(rows.getString(3))));
            }
            return List.copyOf(result);
        }
    }

    static boolean hasMailHeader(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var header = stream.readNBytes(72);
            return header.length == 72 && Arrays.equals(header, 0, 16, SQLITE_HEADER, 0, 16)
                    && ByteBuffer.wrap(header).getInt(68) == MAIL_APPLICATION;
        }
    }

    static Path copiedRoot(Path database, Path storedRoot) {
        var directory = database.getParent();
        if (!storedRoot.isAbsolute()) {
            return directory.resolve(storedRoot).normalize();
        }
        var original = storedRoot.normalize();
        if (original.startsWith(directory)) {
            return original;
        }
        // The database still stores the old absolute path after copying its enclosing folder.
        for (var parent = original; parent.getFileName() != null; parent = parent.getParent()) {
            if (parent.getFileName().equals(directory.getFileName())) {
                return directory.resolve(parent.relativize(original));
            }
        }
        return original.getFileName() == null ? null : directory.resolve(original.getFileName());
    }

    static void copyJava(Connection target, Path file, long sourceId, long targetId)
            throws SQLException, IOException {
        try (var check = openLegacy(file);
             var query = check.prepareStatement("SELECT 1 FROM accounts WHERE id=?")) {
            query.setLong(1, sourceId);
            try (var row = query.executeQuery()) {
                if (!row.next()) {
                    throw new IOException("Das gewählte MailArchive-Konto ist nicht mehr vorhanden.");
                }
            }
        }
        try (var attach = target.prepareStatement("ATTACH DATABASE ? AS old_mail")) {
            attach.setString(1, immutableUri(file));
            attach.execute();
        }
        try (var sql = target.createStatement()) {
            sql.execute("CREATE TEMP TABLE source_ids(previous TEXT PRIMARY KEY, current TEXT NOT NULL)");
        }
        transfer(target, """
                INSERT INTO source_ids
                SELECT id, lower(hex(randomblob(16))) FROM old_mail.sources WHERE owner=?
                """, sourceId);
        transfer(target, """
                INSERT INTO sources
                SELECT m.current, ?, s.identity, s.profile FROM old_mail.sources s
                JOIN source_ids m ON s.id=m.previous
                """, targetId);
        transfer(target, """
                UPDATE accounts SET active=(SELECT m.current FROM old_mail.accounts a
                    JOIN source_ids m ON a.active=m.previous WHERE a.id=?), needs_verify=1 WHERE id=?
                """, sourceId, targetId);
        if (table(target, "old_mail", "remote_file")) {
            transfer(target, """
                    INSERT INTO remote_file
                    SELECT ?, m.current, r.object, r.box, r.path, r.hash, r.size, r.modified, -1, 0
                    FROM old_mail.remote_file r JOIN source_ids m ON r.source=m.previous WHERE r.owner=?
                    """, targetId, sourceId);
        }
        if (table(target, "old_mail", "placement")) {
            transfer(target, """
                    INSERT INTO placement SELECT ?, path,hash,origin FROM old_mail.placement WHERE owner=?
                    """, targetId, sourceId);
        }
        if (table(target, "old_mail", "observed_file")) {
            transfer(target, """
                    INSERT INTO observed_file SELECT ?, path, hash, first_seen, origin
                    FROM old_mail.observed_file WHERE owner=?
                    """, targetId, sourceId);
        }
        if (table(target, "old_mail", "jmap_account")) {
            copySourceTable(target, "jmap_account", "d.account");
        }
        if (table(target, "old_mail", "jmap_state")) {
            copySourceTable(target, "jmap_state", "d.email,d.mailbox");
        }
        if (table(target, "old_mail", "jmap_object")) {
            copySourceTable(target, "jmap_object", "d.kind,d.id,d.data");
        }
    }

    static void copyGo(Connection target, Folder folder, ArchiveDatabase.Account account,
                       ArchiveDatabase.Source source) throws IOException, SQLException {
        if (folder.synchronization() == null || !Files.isRegularFile(folder.synchronization(), LinkOption.NOFOLLOW_LINKS)
                || source == null) {
            return;
        }
        try (var from = openClosed(folder.synchronization());
             var query = from.prepareStatement("""
                     SELECT mailbox,uidvalidity,uid,sha256,archive_path FROM messages
                     WHERE account=? AND state='bound' AND uidvalidity>0 AND uid>0
                     """);
             var insert = target.prepareStatement("""
                     INSERT OR IGNORE INTO remote_file(owner,source,object,box,path,hash,size,modified,present,checked)
                     VALUES (?,?,?,?,?,?,?,?,-1,0)
                     """)) {
            query.setString(1, folder.accountKey());
            var archive = new ArchiveFolder(account.root());
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    String hash = rows.getString(4).toLowerCase(Locale.ROOT);
                    if (!hash.matches("[0-9a-f]{64}")) {
                        continue;
                    }
                    Path file;
                    try {
                        file = archive.message(rows.getString(5));
                    } catch (IllegalArgumentException | IOException unavailable) {
                        continue;
                    }
                    var stamp = ArchiveFolder.Stamp.read(file);
                    String box = rows.getLong(2) + ":" + rows.getLong(3) + ":" + rows.getString(1);
                    insert.setLong(1, account.id());
                    insert.setString(2, source.id());
                    insert.setString(3, "uid:" + box);
                    insert.setString(4, box);
                    insert.setString(5, archive.key(file));
                    insert.setString(6, hash);
                    insert.setLong(7, stamp.size());
                    insert.setString(8, stamp.modified().toString());
                    insert.addBatch();
                }
            }
            insert.executeBatch();
        }
    }

    static boolean removableSearchIndex(Path path) throws IOException, SQLException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(path.resolveSibling(path.getFileName() + "-wal"), LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(path.resolveSibling(path.getFileName() + "-shm"), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        var tables = Set.of("mail", "mail_fts", "mail_fts_data", "mail_fts_idx", "mail_fts_docsize",
                "mail_fts_config");
        try (var db = openClosed(path); var sql = db.createStatement();
             var objects = sql.executeQuery("SELECT name, sql FROM sqlite_schema WHERE type='table'")) {
            boolean mail = false;
            boolean search = false;
            while (objects.next()) {
                String name = objects.getString(1);
                if (!tables.contains(name)) {
                    return false;
                }
                mail |= name.equals("mail");
                search |= name.equals("mail_fts") && objects.getString(2).toLowerCase(Locale.ROOT).contains("using fts5");
            }
            if (!mail || !search) {
                return false;
            }
            try (var columns = sql.executeQuery("PRAGMA table_info(mail)")) {
                var names = new java.util.HashSet<String>();
                while (columns.next()) {
                    names.add(columns.getString("name"));
                }
                return names.containsAll(Set.of("path", "size", "mtime", "dir", "href", "body"))
                        && Set.of("path", "size", "mtime", "dir", "href", "eml_href", "sent",
                                "subject", "sender", "recipient", "cc", "body").containsAll(names);
            }
        }
    }

    private static Connection openLegacy(Path path) throws IOException, SQLException {
        var db = openClosed(path);
        try (var sql = db.createStatement()) {
            try (var id = sql.executeQuery("PRAGMA application_id")) {
                if (!id.next() || id.getLong(1) != MAIL_APPLICATION) {
                    throw new IOException("Keine unterstützte MailArchive-Datenbank.");
                }
            }
            try (var version = sql.executeQuery("PRAGMA user_version")) {
                if (!version.next() || (version.getInt(1) != 1 && version.getInt(1) != 2)) {
                    throw new IOException("Unbekannte Version der MailArchive-Datenbank.");
                }
            }
            return db;
        } catch (SQLException | IOException invalid) {
            db.close();
            throw invalid;
        }
    }

    private static Connection openClosed(Path path) throws IOException, SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + immutableUri(path));
    }

    private static String immutableUri(Path path) throws IOException {
        Path file = path.toRealPath();
        if (!Files.isRegularFile(file) || Files.exists(file.resolveSibling(file.getFileName() + "-wal"))
                || Files.exists(file.resolveSibling(file.getFileName() + "-journal"))) {
            throw new IOException("Die Quelldatenbank muss vor der Übernahme geschlossen sein.");
        }
        return file.toUri().toASCIIString() + "?mode=ro&immutable=1";
    }

    private static String value(Map<?, ?> map, String key) {
        return java.util.Objects.toString(map.get(key), "");
    }

    private static boolean table(Connection db, String schema, String name) throws SQLException {
        try (var query = db.prepareStatement("SELECT 1 FROM " + schema + ".sqlite_schema WHERE name=? AND type='table'")) {
            query.setString(1, name);
            try (var result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void transfer(Connection db, String sql, long... values) throws SQLException {
        try (var query = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                query.setLong(i + 1, values[i]);
            }
            query.executeUpdate();
        }
    }

    private static void copySourceTable(Connection db, String name, String columns) throws SQLException {
        transfer(db, "INSERT INTO " + name + " SELECT m.current," + columns + " FROM old_mail." + name
                + " d JOIN source_ids m ON d.source=m.previous");
    }

    private MailMigration() {}
}
