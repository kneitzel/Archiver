package de.neitzel.archiver.archive;

import java.io.IOException;
import java.sql.SQLException;

enum MailRun {
    FETCH, VERIFY, DELETE;

    @FunctionalInterface
    interface Permission {
        void check() throws IOException, SQLException;
    }
}
