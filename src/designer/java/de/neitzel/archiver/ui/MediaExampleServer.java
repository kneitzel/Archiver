package de.neitzel.archiver.ui;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import javafx.application.Platform;

/** A session-local image origin. The request count remains observable even on reload. */
final class MediaExampleServer implements AutoCloseable {
    /** Local protocol fixture used to exercise synchronization. */
    private final HttpServer server;
    /** Location of the file or archive entry. */
    private final String path;
    /** Status control showing resource requests made by the sample document. */
    private final AtomicInteger requests = new AtomicInteger();
    /** Image used by media example server. */
    private static final byte[] IMAGE = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAABgAAAAQCAIAAACDRijCAAAAGklEQVR4nGMQrPehCmIYNWjUoFGDRg2iDAEAqCBKEDDGJ0sAAAAASUVORK5CYII=");

    /**
     * Creates the loopback resource server used by the receipt example.
     *
     * @param status listener receiving the count of fixture HTTP requests
     * @return the loopback resource server used by the receipt example
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static MediaExampleServer receipt(IntConsumer status) throws IOException {
        return new MediaExampleServer(status, "/rechnung.png", Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAABoAAAAQCAIAAACHs/j/AAAAG0lEQVR4nGOQS1lFRcQwatyocaPGjRo3WI0DAOve55BbxQdoAAAAAElFTkSuQmCC"));
    }

    /**
     * Initializes the media example server with the supplied status.
     *
     * @param status listener receiving the count of fixture HTTP requests
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    MediaExampleServer(IntConsumer status) throws IOException {
        this(status, "/lieferung.png", IMAGE);
    }

    /**
     * Initializes the media example server with the supplied status.
     *
     * @param status listener receiving the count of fixture HTTP requests
     * @param path location of the file or archive entry
     * @param image image to render in the reader
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    private MediaExampleServer(IntConsumer status, String path, byte[] image) throws IOException {
        this.path = path;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            try (exchange) {
                int count = requests.incrementAndGet();
                Platform.runLater(() -> status.accept(count));
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.sendResponseHeaders(200, image.length);
                exchange.getResponseBody().write(image);
            }
        });
        server.start();
    }

    /**
     * Builds the loopback URL for a sample image.
     *
     * @return the loopback URL for a sample image
     */
    String image() { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }
    /** Ends the example session and releases its owned resources. */
    public void close() { server.stop(0); }
}
