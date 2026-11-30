package de.neitzel.archiver.ui;

import java.util.concurrent.CancellationException;

/** Gives foreground reads priority at safe boundaries of an archive scan. */
final class ScanPriority {

    /** Creates an instance of {@code ScanPriority}. */
    ScanPriority() {}

    /** Number of foreground reads with priority over the background scan. */
    private int readers;
    /** Whether closed applies to the current scan priority. */
    private boolean closed;

    /** Registers a foreground read that takes priority over the background scan. */
    synchronized void beginRead() {
        readers++;
    }

    /** Releases the foreground read and lets the background scan resume. */
    synchronized void endRead() {
        readers--;
        notifyAll();
    }

    /** Persists mailbox and email inventories together with their JMAP state tokens. */
    synchronized void checkpoint() {
        try {
            while (!closed && readers > 0) wait();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        }
        if (closed) throw new CancellationException();
    }

    /** Releases the resources held by scan priority. */
    synchronized void close() {
        closed = true;
        notifyAll();
    }
}
