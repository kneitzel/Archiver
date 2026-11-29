package de.neitzel.archiver.archive;

import java.io.IOException;
import java.sql.SQLException;

/** Phases that distinguish fetching, verification and authorized remote deletion. */
enum MailRun {
    /** Fetch option in the mail run selection. */
    FETCH,
    /** Verify option in the mail run selection. */
    VERIFY,
    /** Delete option in the mail run selection. */
    DELETE;

    /** Revalidates authorization immediately before the restricted server operation. */
    @FunctionalInterface
    interface Permission {
        /**
         * Rechecks the current permission before performing a restricted server operation.
         *
         * @throws IOException if the required file cannot be accessed or its contents are invalid
         * @throws SQLException if the archive catalog cannot execute the database operation
         */
        void check() throws IOException, SQLException;
    }
}
