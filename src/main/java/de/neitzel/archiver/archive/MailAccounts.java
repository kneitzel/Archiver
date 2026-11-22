package de.neitzel.archiver.archive;

import de.neitzel.archiver.core.LocalArchive;
import de.neitzel.archiver.document.DocumentContent;
import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

public final class MailAccounts {
    public enum Phase { DISABLED, ENABLED, VERIFIED, RELEASED }

    public record ImportCandidate(String name, Path emlRoot, boolean insideArchive, boolean hasConfiguration) {}

    public record Imported(ArchiveDatabase.Account account, String cleanup) {}

    public record LegacyCandidate(Path source, Path emlRoot, String name, Long sourceAccount) {}

    public record LegacyImport(ArchiveDatabase.Account account, LocalArchive.Snapshot snapshot, String cleanup) {}

    private record LegacyState(ArchiveDatabase.Account account, boolean configured, boolean imported, boolean indexed) {
        boolean blocks(Path root) {
            Path existing = account.root();
            if (existing.equals(root)) {
                return imported ? indexed : configured;
            }
            return existing.startsWith(root) || root.startsWith(existing);
        }
    }

    public record CheckedMessage(String path, String result) {
        @Override public String toString() {
            return path + " · " + result;
        }
    }

    public record Report(int downloaded, long confirmed, long unconfirmed, int deleted,
                         List<CheckedMessage> checks) {}

    private record FileIdentity(Object key, java.nio.file.attribute.FileTime created) {
        static FileIdentity read(Path file) throws IOException {
            var attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return new FileIdentity(attributes.fileKey(), attributes.fileKey() == null
                    ? attributes.creationTime() : null);
        }
    }

    private record Site(Path folder, FileIdentity root, FileIdentity catalog, FileIdentity account) {}

    private record Session(ArchiveDatabase.Source source, Site site, Phase phase) {}
    private record Created(Path path, FileIdentity identity) {
        static Created at(Path path) throws IOException {
            return new Created(path, FileIdentity.read(path));
        }
    }

    private final LocalArchive archive;
    private final ArchiveDatabase database;
    private final Transport transport;
    // Grants are intentionally local to an open archive session. Restoring or reopening starts disabled.
    private final Map<Long, Session> sessions = new HashMap<>();

    public MailAccounts(LocalArchive archive) throws IOException, SQLException {
        this(archive, MailAccounts::runTransport);
    }

    MailAccounts(LocalArchive archive, Transport transport) throws IOException, SQLException {
        if (archive.isReadOnly()) {
            throw new IOException("Das Archiv ist schreibgeschützt.");
        }
        this.archive = archive;
        this.transport = transport;
        database = ArchiveDatabase.forArchive(archive.getRoot().resolve(LocalArchive.DATABASE_NAME));
    }

    public List<ArchiveDatabase.Account> accounts() throws SQLException {
        return database.accounts();
    }

    public ArchiveDatabase.Source active(ArchiveDatabase.Account account) throws SQLException {
        return database.active(account.id());
    }

    public static List<ArchiveDatabase.Account> inspectDatabase(Path file) throws IOException, SQLException {
        return MailMigration.accounts(file);
    }

    public ImportCandidate inspectFolder(Path path) throws IOException {
        var source = MailMigration.folder(path);
        return new ImportCandidate(source.name(), source.eml(), source.eml().startsWith(archive.getRoot()),
                source.profile() != null);
    }

    public List<LegacyCandidate> detectLegacy(LocalArchive.Snapshot snapshot) throws SQLException {
        var candidates = new ArrayList<LegacyCandidate>();
        for (var entry : snapshot.entries()) {
            var file = archive.getRoot().resolve(entry.path());
            try {
                if (entry.name().equals("config.yml")) {
                    var folder = MailMigration.folder(file.getParent());
                    if (folder.searchIndex() != null) {
                        candidates.add(new LegacyCandidate(file, folder.eml(), folder.name(), null));
                    }
                } else if (!DocumentContent.supported(entry.extension()) && MailMigration.hasMailHeader(file)) {
                    for (var account : MailMigration.accounts(file)) {
                        var root = MailMigration.copiedRoot(file, account.root());
                        if (root != null) {
                            candidates.add(new LegacyCandidate(file, root, account.name(), account.id()));
                        }
                    }
                }
            } catch (IOException | SQLException unavailable) {
                // A source that is incomplete, unavailable or open elsewhere can be checked on the next scan.
            }
        }
        try (var connection = database.connect()) {
            var states = legacyStates(connection);
            var byRoot = new HashMap<Path, List<LegacyCandidate>>();
            for (var candidate : candidates) {
                if (localLegacyRoot(candidate.emlRoot())
                        && states.stream().noneMatch(state -> state.blocks(candidate.emlRoot()))) {
                    byRoot.computeIfAbsent(candidate.emlRoot(), unused -> new ArrayList<>()).add(candidate);
                }
            }
            var detected = new ArrayList<LegacyCandidate>();
            for (var sameRoot : byRoot.values()) {
                var javaSources = sameRoot.stream().filter(candidate -> candidate.sourceAccount() != null).toList();
                var preferred = javaSources.isEmpty() ? sameRoot : javaSources;
                if (preferred.size() == 1) {
                    detected.add(preferred.getFirst());
                }
            }
            detected.sort(Comparator.comparing(LegacyCandidate::emlRoot));
            return List.copyOf(detected);
        }
    }

    public synchronized LegacyImport importLegacy(LegacyCandidate candidate) throws IOException, SQLException {
        var root = candidate.emlRoot();
        var file = candidate.source();
        if (!localLegacyRoot(root) || !file.startsWith(archive.getRoot()) || !file.equals(file.toRealPath())) {
            throw new IOException("Der erkannte Altarchiv-Ordner ist nicht mehr am erwarteten Ort.");
        }
        var folder = candidate.sourceAccount() == null ? MailMigration.folder(file.getParent()) : null;
        if (folder != null && (folder.searchIndex() == null || !folder.eml().equals(root))) {
            throw new IOException("Der erkannte Altarchiv-Ordner hat sich geändert.");
        }
        if (folder == null && MailMigration.accounts(file).stream().noneMatch(old ->
                old.id() == candidate.sourceAccount() && root.equals(MailMigration.copiedRoot(file, old.root())))) {
            throw new IOException("Das erkannte MailArchive-Konto hat sich geändert.");
        }
        ArchiveDatabase.Account account;
        try (var connection = database.connect()) {
            connection.setAutoCommit(false);
            var states = legacyStates(connection);
            if (states.stream().anyMatch(state -> state.blocks(root))) {
                throw new IOException("Der Ordner gehört bereits zu einem konfigurierten Mailkonto.");
            }
            var existing = states.stream().filter(state -> state.account().root().equals(root))
                    .findFirst().orElse(null);
            account = existing == null ? database.locate(connection, 0, candidate.name(), root) : existing.account();
            if (existing == null || !existing.imported()) {
                if (folder == null) {
                    MailMigration.copyJava(connection, file, candidate.sourceAccount(), account.id());
                } else {
                    var source = folder.profile() == null ? null
                            : database.configure(connection, account.id(), folder.profile());
                    MailMigration.copyGo(connection, folder, account, source);
                }
                try (var insert = connection.prepareStatement("INSERT INTO legacy_mail_imports VALUES (?,0)")) {
                    insert.setLong(1, account.id());
                    insert.executeUpdate();
                }
            }
            archive.markMailFolder(root);
            connection.commit();
        }
        sessions.remove(account.id());
        LocalArchive.Snapshot snapshot = folder == null ? archive.refresh() : archive.rebuildSearchIndex();
        String cleanup = "";
        if (folder != null) {
            cleanup = finishFolder(folder, account, snapshot);
            if (!cleanup.isEmpty() && Files.notExists(folder.searchIndex(), LinkOption.NOFOLLOW_LINKS)) {
                snapshot = archive.refresh();
            }
        }
        try (var connection = database.connect();
             var update = connection.prepareStatement("UPDATE legacy_mail_imports SET indexed=1 WHERE owner=?")) {
            update.setLong(1, account.id());
            update.executeUpdate();
        }
        return new LegacyImport(account, snapshot, cleanup);
    }

    private boolean localLegacyRoot(Path root) {
        try {
            return !root.equals(archive.getRoot()) && root.startsWith(archive.getRoot())
                    && root.equals(root.toRealPath()) && Files.isDirectory(root);
        } catch (IOException unavailable) {
            return false;
        }
    }

    private List<LegacyState> legacyStates(Connection connection) throws SQLException {
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                SELECT a.id,a.name,a.root,EXISTS(SELECT 1 FROM sources s WHERE s.owner=a.id),
                       m.owner IS NOT NULL,COALESCE(m.indexed,0)
                FROM accounts a LEFT JOIN legacy_mail_imports m ON a.id=m.owner
                """)) {
            var states = new ArrayList<LegacyState>();
            while (rows.next()) {
                var account = new ArchiveDatabase.Account(rows.getLong(1), rows.getString(2),
                        ArchiveDatabase.resolveRoot(database.file(), rows.getString(3)));
                states.add(new LegacyState(account, rows.getBoolean(4), rows.getBoolean(5), rows.getBoolean(6)));
            }
            return states;
        }
    }

    public synchronized Imported importFolder(Path source, String target, String name)
            throws IOException, SQLException {
        var folder = MailMigration.folder(source);
        var registered = folder.searchIndex() == null ? null : accounts().stream()
                .filter(account -> account.root().equals(folder.eml()) && account.name().equals(name.strip()))
                .findFirst().orElse(null);
        var account = registered != null ? registered : adopt(folder.eml(), target, name, (connection, created) -> {
            var settings = folder.profile() == null ? null
                    : database.configure(connection, created.id(), folder.profile());
            MailMigration.copyGo(connection, folder, created, settings);
        });
        // A rebuilt index must be durable before an old index can become redundant.
        String note = finishFolder(folder, account, archive.rebuildSearchIndex());
        if (!note.isEmpty() && Files.notExists(folder.searchIndex(), LinkOption.NOFOLLOW_LINKS)) {
            archive.refresh();
        }
        return new Imported(account, note);
    }

    private String finishFolder(MailMigration.Folder folder, ArchiveDatabase.Account account,
                                LocalArchive.Snapshot snapshot) throws IOException, SQLException {
        if (!folder.eml().equals(account.root()) || folder.searchIndex() == null
                || !Files.exists(folder.searchIndex(), LinkOption.NOFOLLOW_LINKS)) {
            return "";
        }
        String prefix = archive.getRoot().relativize(account.root()).toString()
                .replace(java.io.File.separatorChar, '/') + "/";
        if (snapshot.entries().stream().anyMatch(entry -> entry.path().startsWith(prefix)
                && entry.extension().equals("eml") && (entry.digest() == null
                || entry.searchStatus().startsWith("Datei unlesbar")
                || entry.searchStatus().startsWith("Datei wurde")))) {
            return "Altindex behalten. Einige EML-Dateien konnten nicht vollständig indiziert werden.";
        }
        return cleanup(folder.searchIndex());
    }

    public synchronized Imported importDatabase(Path file, ArchiveDatabase.Account old, Path emlRoot,
                                                 String target, String name) throws IOException, SQLException {
        MailMigration.accounts(file);
        var account = adopt(emlRoot.toRealPath(), target, name,
                (connection, created) -> MailMigration.copyJava(connection, file, old.id(), created.id()));
        archive.rebuildSearchIndex();
        return new Imported(account, "");
    }

    public synchronized ArchiveDatabase.Source configure(ArchiveDatabase.Account account,
                                                          ArchiveDatabase.Profile profile)
            throws IOException, SQLException {
        currentSite(account);
        var before = active(account);
        var configured = database.configure(account.id(), profile);
        if (!configured.equals(before)) {
            sessions.remove(account.id());
        }
        return configured;
    }

    public synchronized Phase phase(ArchiveDatabase.Account account) throws IOException, SQLException {
        var state = sessions.get(account.id());
        if (state != null && state.source().equals(active(account)) && state.site().equals(currentSite(account))) {
            return state.phase();
        }
        sessions.remove(account.id());
        return Phase.DISABLED;
    }

    public synchronized void enable(ArchiveDatabase.Account account) throws IOException, SQLException {
        var source = active(account);
        if (source == null) {
            throw new IOException("Zuerst eine Serververbindung einrichten.");
        }
        sessions.put(account.id(), new Session(source, currentSite(account), Phase.ENABLED));
    }

    public synchronized void release(ArchiveDatabase.Account account) throws IOException, SQLException {
        var session = require(account, Phase.VERIFIED);
        if (session.phase() != Phase.VERIFIED || session.source().profile().days() <= 0) {
            throw new IOException("Zur Freigabe wird ein erfolgreicher Prüflauf und eine Aufbewahrungsfrist benötigt.");
        }
        sessions.put(account.id(), new Session(session.source(), session.site(), Phase.RELEASED));
    }

    public synchronized void revoke(ArchiveDatabase.Account account) throws IOException, SQLException {
        var session = require(account, Phase.RELEASED);
        sessions.put(account.id(), new Session(session.source(), session.site(), Phase.VERIFIED));
    }

    public Report fetch(ArchiveDatabase.Account account, String secret, Consumer<String> progress) throws Exception {
        return synchronize(account, secret, progress, MailRun.FETCH);
    }

    public Report verify(ArchiveDatabase.Account account, String secret, Consumer<String> progress) throws Exception {
        return synchronize(account, secret, progress, MailRun.VERIFY);
    }

    public Report delete(ArchiveDatabase.Account account, String secret, Consumer<String> progress) throws Exception {
        return synchronize(account, secret, progress, MailRun.DELETE);
    }

    private synchronized Report synchronize(ArchiveDatabase.Account account, String secret, Consumer<String> progress,
                                            MailRun mode) throws Exception {
        var required = mode == MailRun.DELETE ? Phase.RELEASED : Phase.ENABLED;
        var session = require(account, required);
        if (mode == MailRun.VERIFY) {
            session = new Session(session.source(), session.site(), Phase.ENABLED);
            sessions.put(account.id(), session);
        }
        var expected = session;
        MailRun.Permission check = () -> {
            var current = require(account, required);
            if (!current.equals(expected)) {
                throw new IOException("Konto, Verbindung oder Speicherort wurde geändert.");
            }
        };
        var index = database.index(account, archive::checkMailPlacement);
        TransportResult result;
        try {
            check.check();
            result = transport.run(index, session.source(), secret, progress, mode, check);
            check.check();
            archive.refresh();
        } catch (Exception failure) {
            if (mode == MailRun.DELETE) {
                sessions.remove(account.id());
            }
            // A failed network run may have archived files before losing the connection.
            try {
                archive.refresh();
            } catch (Exception indexing) {
                failure.addSuppressed(indexing);
            }
            throw failure;
        }
        long unconfirmed;
        List<CheckedMessage> checks = List.of();
        try (var connection = database.connect()) {
            unconfirmed = new SyncStore(index, connection, session.source().id(),
                    session.source().profile().protocol()).unconfirmedCount();
            if (mode == MailRun.VERIFY) {
                checks = checkReport(connection, account, session.source());
            }
        }
        if (mode == MailRun.VERIFY) {
            sessions.put(account.id(), new Session(session.source(), session.site(), Phase.VERIFIED));
        }
        return new Report(result.downloaded(), result.confirmed(), unconfirmed, result.deleted(), checks);
    }

    private static List<CheckedMessage> checkReport(java.sql.Connection connection,
                                                    ArchiveDatabase.Account account,
                                                    ArchiveDatabase.Source source) throws SQLException {
        var result = new ArrayList<CheckedMessage>();
        try (var query = connection.prepareStatement("""
                SELECT DISTINCT r.path, CASE
                    WHEN r.present=1 THEN 'Bestätigt'
                    WHEN m.path IS NULL THEN 'Übersprungen · lokale EML fehlt'
                    WHEN m.hash IS NULL THEN 'Übersprungen · lokale EML nicht lesbar'
                    WHEN m.hash<>r.hash THEN 'Übersprungen · lokale EML geändert'
                    WHEN r.present=0 THEN 'Übersprungen · auf dem Server nicht gefunden'
                    ELSE 'Übersprungen · Zuordnung nicht eindeutig oder außerhalb des Abgleichbereichs'
                END AS reason
                FROM remote_file r LEFT JOIN mail m ON r.owner=m.owner AND r.path=m.path
                WHERE r.owner=? AND r.source=? ORDER BY r.path, reason
                """)) {
            query.setLong(1, account.id());
            query.setString(2, source.id());
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    result.add(new CheckedMessage(rows.getString(1), rows.getString(2)));
                }
            }
        }
        return List.copyOf(result);
    }

    @FunctionalInterface
    interface Transport {
        TransportResult run(ArchiveIndex index, ArchiveDatabase.Source source, String secret,
                            Consumer<String> progress, MailRun mode, MailRun.Permission permission) throws Exception;
    }

    record TransportResult(int downloaded, long confirmed, int deleted) {
        static TransportResult imap(ImapImport.Result result) throws Exception {
            if (result.fetchError() != null) {
                throw result.fetchError();
            }
            if (result.retentionError() != null) {
                throw result.retentionError();
            }
            return new TransportResult(result.saved(), result.confirmed(), result.deleted());
        }

        static TransportResult jmap(JmapImport.Result result) {
            return new TransportResult(result.downloaded(), result.confirmed(), result.deleted());
        }
    }

    private static TransportResult runTransport(ArchiveIndex index, ArchiveDatabase.Source source, String secret,
                                                 Consumer<String> progress, MailRun mode,
                                                 MailRun.Permission permission) throws Exception {
        return switch (source.profile().protocol()) {
            case "IMAP" -> TransportResult.imap(new ImapImport().run(index, source.profile().imap(), secret,
                    item -> progress.accept(item.mailbox() == null ? "IMAP-Abruf beendet"
                            : "IMAP · " + item.mailbox() + " · " + item.saved() + " geladen"), mode, permission));
            case "JMAP" -> TransportResult.jmap(new JmapImport().run(index, source, secret, progress, mode, permission));
            default -> throw new IOException("Unbekanntes Mailprotokoll.");
        };
    }

    private Session require(ArchiveDatabase.Account account, Phase minimum) throws IOException, SQLException {
        if (phase(account).compareTo(minimum) < 0) {
            throw new IOException(minimum == Phase.RELEASED ? "Serverlöschungen sind für dieses Konto gesperrt."
                    : "Der Mailabgleich muss zuerst aktiviert werden.");
        }
        return sessions.get(account.id());
    }

    private Site currentSite(ArchiveDatabase.Account account) throws IOException, SQLException {
        archive.checkMailAccount(account.root());
        var current = accounts().stream().filter(a -> a.id() == account.id()).findFirst().orElse(null);
        if (!account.equals(current) || !account.root().equals(account.root().toRealPath())
                || !archive.getRoot().equals(archive.getRoot().toRealPath())) {
            throw new IOException("Der Speicherort des Mailkontos wurde geändert.");
        }
        return new Site(account.root(), FileIdentity.read(archive.getRoot()), FileIdentity.read(database.file()),
                FileIdentity.read(account.root()));
    }

    @FunctionalInterface
    private interface Transfer {
        void apply(java.sql.Connection target, ArchiveDatabase.Account account) throws IOException, SQLException;
    }

    private ArchiveDatabase.Account adopt(Path source, String target, String name, Transfer transfer)
            throws IOException, SQLException {
        Path canonical = source.toRealPath();
        if (!Files.isDirectory(canonical) || name.isBlank()) {
            throw new IOException("Kontoname und EML-Ordner angeben.");
        }
        boolean copy = !canonical.startsWith(archive.getRoot());
        var destination = copy ? destination(target) : canonical;
        if (destination.equals(archive.getRoot())) {
            throw new IOException("Ein Mailkonto benötigt einen eigenen Unterordner im Archiv.");
        }
        if (accounts().stream().anyMatch(account -> destination.startsWith(account.root())
                || account.root().startsWith(destination))) {
            throw new IOException("Der Ordner überschneidet sich mit einem bestehenden Mailkonto.");
        }
        var created = new ArrayList<Created>();
        try {
            if (copy) {
                copyEml(canonical, destination, created);
            }
            try (var connection = database.connect()) {
                connection.setAutoCommit(false);
                var imported = database.locate(connection, 0, name, destination);
                transfer.apply(connection, imported);
                archive.markMailFolder(destination);
                if (copy) {
                    created.add(Created.at(destination.resolve(".config")));
                }
                connection.commit();
                return imported;
            }
        } catch (IOException | SQLException | RuntimeException failure) {
            // Remove only paths created by this copy, including its generated folder configuration.
            if (copy && !created.isEmpty()) {
                removeCreated(created, failure);
            }
            throw failure;
        }
    }

    private Path destination(String path) throws IOException {
        var relative = Path.of(path.strip());
        var target = archive.getRoot().resolve(relative).normalize();
        if (relative.isAbsolute() || target.equals(archive.getRoot()) || !target.startsWith(archive.getRoot())) {
            throw new IOException("Bitte einen relativen Zielpfad im Archiv angeben.");
        }
        Path parent = target;
        while (!Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            parent = parent.getParent();
        }
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) || !parent.equals(parent.toRealPath())) {
            throw new IOException("Zielpfad zeigt auf einen anderen Ort.");
        }
        return target;
    }

    private static void copyEml(Path source, Path destination, List<Created> created) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            try (var files = Files.list(destination)) {
                if (files.findAny().isPresent()) {
                    throw new DirectoryNotEmptyException(destination.toString());
                }
            }
        }
        createDirectories(destination, created);
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                var target = destination.resolve(source.relativize(directory));
                createDirectories(target, created);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (attributes.isRegularFile() && file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".eml")) {
                    var target = destination.resolve(source.relativize(file));
                    Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS);
                    created.add(Created.at(target));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void createDirectories(Path directory, List<Created> created) throws IOException {
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
            createDirectories(directory.getParent(), created);
            Files.createDirectory(directory);
            created.add(Created.at(directory));
        } else if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.equals(directory.toRealPath())) {
            throw new IOException("Zielordner hat sich geändert: " + directory);
        }
    }

    private static void removeCreated(List<Created> created, Exception failure) {
        // The target was verified empty before copying. Never clean a pre-existing archive folder.
        for (var file : created.reversed()) {
            try {
                var path = file.path();
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)
                        && path.getParent().equals(path.getParent().toRealPath())
                        && file.identity().equals(FileIdentity.read(path))) {
                    Files.delete(path);
                }
            } catch (IOException e) {
                failure.addSuppressed(e);
            }
        }
    }

    private static String cleanup(Path path) {
        try {
            var before = FileIdentity.read(path);
            if (MailMigration.removableSearchIndex(path) && before.equals(FileIdentity.read(path))
                    && Files.notExists(path.resolveSibling(path.getFileName() + "-wal"), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(path.resolveSibling(path.getFileName() + "-journal"), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(path.resolveSibling(path.getFileName() + "-shm"), LinkOption.NOFOLLOW_LINKS)) {
                Files.delete(path);
                return "Der alte Volltextindex wurde entfernt.";
            }
        } catch (IOException | SQLException e) {
            return "Der alte Volltextindex bleibt erhalten: " + e.getMessage();
        }
        return "Der alte Volltextindex bleibt erhalten, da seine ausschließliche Nutzung als Suchindex nicht feststeht.";
    }
}
