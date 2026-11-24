package de.neitzel.archiver.archive;

import de.neitzel.archiver.core.LocalArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public final class MailAccounts {
    public enum Phase { DISABLED, ENABLED, VERIFIED, RELEASED }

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

    public synchronized ArchiveDatabase.Account create(String name, String folder) throws IOException, SQLException {
        if (name.isBlank()) {
            throw new IOException("Bitte einen Kontonamen angeben.");
        }
        var destination = archive.mailAccountPath(folder);
        var created = new ArrayList<Created>();
        synchronized (archive) {
            try (var connection = database.connect()) {
                connection.setAutoCommit(false);
                var account = database.locate(connection, 0, name, destination);
                createDirectories(destination, created);
                archive.registerMailFolder(destination, connection::commit);
                return account;
            } catch (IOException | SQLException | RuntimeException failure) {
                removeCreated(created, failure);
                throw failure;
            }
        }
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
        // Only remove directories created by this operation, while they still have the same identity.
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
}
