package de.neitzel.archiver.document;

import de.neitzel.archiver.archive.MessageReader.Headers;

/**
 * Metadata extracted from a document and cached with its indexed content.
 *
 * @param mail prepared message with its local MIME reader and preview
 * @param book book metadata or opened publication
 */
public record DocumentMetadata(Mail mail, Book book) {
    /** Empty option in the document metadata selection. */
    public static final DocumentMetadata EMPTY = new DocumentMetadata(null, null);

    /**
     * Envelope metadata retained for the archived email.
     *
     * @param sender sender extracted from the archived message
     * @param recipient message recipients from the envelope
     * @param cc carbon-copy recipients from the message header
     * @param sentEpochSecond mail sending time in seconds since the Unix epoch
     */
    public record Mail(String sender, String recipient, String cc, Long sentEpochSecond) {}
    /**
     * Bibliographic metadata read from an archived publication.
     *
     * @param title title of the publication as recorded in its metadata
     * @param authors author names extracted from the book metadata
     * @param publisher publisher extracted from the publication metadata
     * @param language language of the publication as recorded in its metadata
     */
    public record Book(String title, String authors, String publisher, String language) {}

    /**
     * Constructs searchable document metadata from the parsed mail headers.
     *
     * @param headers message headers extracted from the EML file
     * @return searchable document metadata from the parsed mail headers
     */
    static DocumentMetadata fromMail(Headers headers) {
        return new DocumentMetadata(new Mail(headers.sender(), headers.recipient(), headers.cc(),
                headers.sent() == null ? null : headers.sent().getEpochSecond()), null);
    }
}
