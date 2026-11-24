package de.neitzel.archiver.document;

import de.neitzel.archiver.archive.MessageReader.Headers;

/** Metadata extracted from a document and cached with its indexed content. */
public record DocumentMetadata(Mail mail, Book book) {
    public static final DocumentMetadata EMPTY = new DocumentMetadata(null, null);

    public record Mail(String sender, String recipient, String cc, Long sentEpochSecond) {}
    public record Book(String title, String authors, String publisher, String language) {}

    static DocumentMetadata fromMail(Headers headers) {
        return new DocumentMetadata(new Mail(headers.sender(), headers.recipient(), headers.cc(),
                headers.sent() == null ? null : headers.sent().getEpochSecond()), null);
    }
}
