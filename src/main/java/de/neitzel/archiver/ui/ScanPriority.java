package de.neitzel.archiver.ui;

import java.util.concurrent.CancellationException;

/** Gives foreground reads priority at safe boundaries of an archive scan. */
final class ScanPriority {
    private int readers;
    private boolean closed;

    synchronized void beginRead() {
        readers++;
    }

    synchronized void endRead() {
        readers--;
        notifyAll();
    }

    synchronized void checkpoint() {
        try {
            while (!closed && readers > 0) wait();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        }
        if (closed) throw new CancellationException();
    }

    synchronized void close() {
        closed = true;
        notifyAll();
    }
}
