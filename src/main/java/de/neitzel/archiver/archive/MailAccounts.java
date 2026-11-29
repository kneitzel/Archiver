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

/** Coordinates per-folder mail accounts, local verification and explicit release of server-side retention. */
public final class MailAccounts {
    /** Required sequence of account setup, verification and server-retention release. */
    public enum Phase {
        /** Disabled option in the phase selection. */
        DISABLED,
        /** Enabled option in the phase selection. */
        ENABLED,
        /** Verified option in the phase selection. */
        VERIFIED,
        /** Released option in the phase selection. */
        RELEASED }

    /**
     * Local file and verification outcome recorded for a synchronized message.
     *
     * @param path location of the file or archive entry
     * @param result completed operation or search result to process
     */
    public record CheckedMessage(String path, String result) {
        /** {@inheritDoc} */
        @Override public String toString() {
            return path + " · " + result;
        }
    }

    /**
     * Download, verification and deletion counts together with per-message checks.
     *
     * @param downloaded number of messages retrieved during synchronization
     * @param confirmed count of remote objects whose local copies were verified
     * @param unconfirmed count of server bindings whose presence could not be verified
     * @param deleted number or inventory of removed entries
     * @param checks verification results to include in the report
     */
    public record Report(int downloaded, long confirmed, long unconfirmed, int deleted,
                         List<CheckedMessage> checks) {}

    /**
     * Filesystem identity captured before conditional rollback of a created path.
     *
     * @param key filesystem provider's stable file key when available
     * @param created paths created by the current operation
     */
    private record FileIdentity(Object key, java.nio.file.attribute.FileTime created) {
        /**
         * Reads filesystem identity attributes without following symbolic links.
         *
         * @param file file accessed by the operation
         * @return file key and creation time captured for rollback
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        static FileIdentity read(Path file) throws IOException {
            var attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return new FileIdentity(attributes.fileKey(), attributes.fileKey() == null
                    ? attributes.creationTime() : null);
        }
    }

    /**
     * Local archive folder and catalog account resolved for synchronization.
     *
     * @param folder local directory selected for this archive operation
     * @param root filesystem identity captured for the archive root
     * @param catalog SQLite catalog used to resolve archive identities
     * @param account filesystem identity of the registered account directory
     */
    private record Site(Path folder, FileIdentity root, FileIdentity catalog, FileIdentity account) {}

    /**
     * Active source, archive location and permission phase used for a mail operation.
     *
     * @param source configured mail synchronization source and its profile
     * @param site account catalog and local directory to synchronize
     * @param phase permission stage reached by the account
     */
    private record Session(ArchiveDatabase.Source source, Site site, Phase phase) {}
    /**
     * Created directory and its filesystem identity, retained for safe rollback.
     *
     * @param path location of the file or archive entry
     * @param identity filesystem identity captured when the path was created
     */
    private record Created(Path path, FileIdentity identity) {
        /**
         * Captures the identity of a newly created path for conditional cleanup.
         *
         * @param path location of the file or archive entry
         * @return the identity of a newly created path for conditional cleanup
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         */
        static Created at(Path path) throws IOException {
            return new Created(path, FileIdentity.read(path));
        }
    }

    /** Archive session or root being accessed. */
    private final LocalArchive archive;
    /** SQLite catalog or index backing the operation. */
    private final ArchiveDatabase database;
    /** Protocol-specific implementation used for mail synchronization. */
    private final Transport transport;
    // Grants are intentionally local to an open archive session. Restoring or reopening starts disabled.
    /** Lookup of sessions maintained by mail accounts. */
    private final Map<Long, Session> sessions = new HashMap<>();

    /**
     * Initializes the mail accounts with the supplied archive.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @throws IOException if the archive is read-only or its account catalog cannot be opened
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public MailAccounts(LocalArchive archive) throws IOException, SQLException {
        this(archive, MailAccounts::runTransport);
    }

    /**
     * Initializes the mail accounts with the supplied archive.
     *
     * @param archive open document archive supplying the inventory and catalog
     * @param transport protocol implementation that performs synchronization
     * @throws IOException if the archive is read-only or its account catalog cannot be opened
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    MailAccounts(LocalArchive archive, Transport transport) throws IOException, SQLException {
        if (archive.isReadOnly()) {
            throw new IOException("Das Archiv ist schreibgeschützt.");
        }
        this.archive = archive;
        this.transport = transport;
        database = ArchiveDatabase.forArchive(archive.getRoot().resolve(LocalArchive.DATABASE_NAME));
    }

    /**
     * Reads the configured mail accounts available in this catalog.
     *
     * @return the configured mail accounts available in this catalog
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public List<ArchiveDatabase.Account> accounts() throws SQLException {
        return database.accounts();
    }

    /**
     * Looks up the source currently selected for the given account.
     *
     * @param account registered local mail account and its archive root
     * @return synchronization source and connection profile
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public ArchiveDatabase.Source active(ArchiveDatabase.Account account) throws SQLException {
        return database.active(account.id());
    }

    /**
     * Persists a source profile and updates permissions when the active configuration changes.
     *
     * @param account registered local mail account and its archive root
     * @param profile server settings and synchronization scope for the account
     * @return configured
     * @throws IOException if the message exchange or local file access fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Determines which mail operation is currently permitted for the selected account.
     *
     * @param account registered local mail account and its archive root
     * @return which mail operation is currently permitted for the selected account
     * @throws IOException if the message exchange or local file access fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized Phase phase(ArchiveDatabase.Account account) throws IOException, SQLException {
        var state = sessions.get(account.id());
        if (state != null && state.source().equals(active(account)) && state.site().equals(currentSite(account))) {
            return state.phase();
        }
        sessions.remove(account.id());
        return Phase.DISABLED;
    }

    /**
     * Enables the selected mail action for the account's current configuration.
     *
     * @param account registered local mail account and its archive root
     * @throws IOException if the account lacks a configured server connection
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void enable(ArchiveDatabase.Account account) throws IOException, SQLException {
        var source = active(account);
        if (source == null) {
            throw new IOException("Zuerst eine Serververbindung einrichten.");
        }
        sessions.put(account.id(), new Session(source, currentSite(account), Phase.ENABLED));
    }

    /**
     * Grants the account permission to perform the release-controlled operation.
     *
     * @param account registered local mail account and its archive root
     * @throws IOException if successful verification or the required retention setting is missing
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void release(ArchiveDatabase.Account account) throws IOException, SQLException {
        var session = require(account, Phase.VERIFIED);
        if (session.phase() != Phase.VERIFIED || session.source().profile().days() <= 0) {
            throw new IOException("Zur Freigabe wird ein erfolgreicher Prüflauf und eine Aufbewahrungsfrist benötigt.");
        }
        sessions.put(account.id(), new Session(session.source(), session.site(), Phase.RELEASED));
    }

    /**
     * Revokes a previously granted permission for this configuration.
     *
     * @param account registered local mail account and its archive root
     * @throws IOException if the message exchange or local file access fails
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    public synchronized void revoke(ArchiveDatabase.Account account) throws IOException, SQLException {
        var session = require(account, Phase.RELEASED);
        sessions.put(account.id(), new Session(session.source(), session.site(), Phase.VERIFIED));
    }

    /**
     * Runs the download phase for the configured account.
     *
     * @param account registered local mail account and its archive root
     * @param secret credential used to authenticate the connection
     * @param progress callback receiving synchronization or scan progress
     * @return synchronization counters and verification details
     * @throws Exception if the underlying operation cannot be completed
     */
    public Report fetch(ArchiveDatabase.Account account, String secret, Consumer<String> progress) throws Exception {
        return synchronize(account, secret, progress, MailRun.FETCH);
    }

    /**
     * Verifies archive copies against the configured mail source.
     *
     * @param account registered local mail account and its archive root
     * @param secret credential used to authenticate the connection
     * @param progress callback receiving synchronization or scan progress
     * @return synchronization counters and verification details
     * @throws Exception if the underlying operation cannot be completed
     */
    public Report verify(ArchiveDatabase.Account account, String secret, Consumer<String> progress) throws Exception {
        return synchronize(account, secret, progress, MailRun.VERIFY);
    }

    /**
     * Runs the release-controlled retention phase for the active account.
     *
     * @param account registered local mail account and its archive root
     * @param secret credential used to authenticate the connection
     * @param progress callback receiving synchronization or scan progress
     * @return synchronization counters and verification details
     * @throws Exception if the underlying operation cannot be completed
     */
    public Report delete(ArchiveDatabase.Account account, String secret, Consumer<String> progress) throws Exception {
        return synchronize(account, secret, progress, MailRun.DELETE);
    }

    /**
     * Coordinates the selected mail operation with the current account and permission state.
     *
     * @param account registered local mail account and its archive root
     * @param secret credential used to authenticate the connection
     * @param progress callback receiving synchronization or scan progress
     * @param mode mail operation permitted for this synchronization phase
     * @return synchronization counters and verification details
     * @throws Exception if the underlying operation cannot be completed
     */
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

    /**
     * Checks the synchronization result before advancing to the next phase.
     *
     * @param connection open connection used by the operation
     * @param account registered local mail account and its archive root
     * @param source configured mail synchronization source and its profile
     * @return ordered results
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /** Protocol-specific boundary for running a mail synchronization phase. */
    @FunctionalInterface
    interface Transport {
        /**
         * Executes a protocol-specific synchronization phase against the selected source.
         *
         * @param index local mail search index and account scope for this synchronization
         * @param source configured mail synchronization source and its profile
         * @param secret credential used to authenticate the connection
         * @param progress callback receiving synchronization or scan progress
         * @param mode mail operation permitted for this synchronization phase
         * @param permission authorization check before a restricted mail operation
         * @return download, verification and deletion counters
         * @throws Exception if the underlying operation cannot be completed
         */
        TransportResult run(ArchiveIndex index, ArchiveDatabase.Source source, String secret,
                            Consumer<String> progress, MailRun mode, MailRun.Permission permission) throws Exception;
    }

    /**
     * Protocol-independent counts for a completed synchronization run.
     *
     * @param downloaded number of messages retrieved during synchronization
     * @param confirmed count of remote objects whose local copies were verified
     * @param deleted number or inventory of removed entries
     */
    record TransportResult(int downloaded, long confirmed, int deleted) {
        /**
         * Propagates fetch or retention errors before translating the IMAP counters.
         *
         * @param result completed operation or search result to process
         * @return download, verification and deletion counters
         * @throws Exception if the underlying operation cannot be completed
         */
        static TransportResult imap(ImapImport.Result result) throws Exception {
            if (result.fetchError() != null) {
                throw result.fetchError();
            }
            if (result.retentionError() != null) {
                throw result.retentionError();
            }
            return new TransportResult(result.saved(), result.confirmed(), result.deleted());
        }

        /**
         * Translates the JMAP synchronization counters into a transport-neutral result.
         *
         * @param result completed operation or search result to process
         * @return download, verification and deletion counters
         */
        static TransportResult jmap(JmapImport.Result result) {
            return new TransportResult(result.downloaded(), result.confirmed(), result.deleted());
        }
    }

    /**
     * Executes the selected protocol-specific synchronization operation.
     *
     * @param index local mail search index and account scope for this synchronization
     * @param source configured mail synchronization source and its profile
     * @param secret credential used to authenticate the connection
     * @param progress callback receiving synchronization or scan progress
     * @param mode mail operation permitted for this synchronization phase
     * @param permission authorization check before a restricted mail operation
     * @return download, verification and deletion counters
     * @throws Exception if the underlying operation cannot be completed
     */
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

    /**
     * Checks that the account has reached the minimum permission phase.
     *
     * @param account registered local mail account and its archive root
     * @param minimum minimum account permission phase required to continue
     * @return active source, local archive site and permission phase
     * @throws IOException if the selected account has not reached the required permission phase
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
    private Session require(ArchiveDatabase.Account account, Phase minimum) throws IOException, SQLException {
        if (phase(account).compareTo(minimum) < 0) {
            throw new IOException(minimum == Phase.RELEASED ? "Serverlöschungen sind für dieses Konto gesperrt."
                    : "Der Mailabgleich muss zuerst aktiviert werden.");
        }
        return sessions.get(account.id());
    }

    /**
     * Resolves the active local account location and catalog.
     *
     * @param account registered local mail account and its archive root
     * @return account root and catalog selected for this run
     * @throws IOException if the account storage location has changed or cannot be identified
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Registers a named mail account under an eligible archive folder.
     *
     * @param name name used to register, select or present the item
     * @param folder folder within the current archive or mailbox scope
     * @return account whose archive or server bindings are being accessed
     * @throws IOException if the account name or chosen folder is invalid or the directory cannot be created
     * @throws SQLException if the archive catalog cannot execute the database operation
     */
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

    /**
     * Records the identity of each newly created directory for rollback.
     *
     * @param directory filesystem directory on which the operation acts
     * @param created paths created by the current operation
     * @throws IOException if a directory cannot be created or its identity changes during setup
     */
    private static void createDirectories(Path directory, List<Created> created) throws IOException {
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
            createDirectories(directory.getParent(), created);
            Files.createDirectory(directory);
            created.add(Created.at(directory));
        } else if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.equals(directory.toRealPath())) {
            throw new IOException("Zielordner hat sich geändert: " + directory);
        }
    }

    /**
     * Cleans up directories created by a failed account setup.
     *
     * @param created paths created by the current operation
     * @param failure error to report or callback receiving a failure
     */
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
