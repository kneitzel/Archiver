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
    private final HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private static final byte[] IMAGE = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAABgAAAAQCAIAAACDRijCAAAAGklEQVR4nGMQrPehCmIYNWjUoFGDRg2iDAEAqCBKEDDGJ0sAAAAASUVORK5CYII=");

    MediaExampleServer(IntConsumer status) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/lieferung.png", exchange -> {
            try (exchange) {
                int count = requests.incrementAndGet();
                Platform.runLater(() -> status.accept(count));
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.sendResponseHeaders(200, IMAGE.length);
                exchange.getResponseBody().write(IMAGE);
            }
        });
        server.start();
    }

    String image() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/lieferung.png"; }
    public void close() { server.stop(0); }
}
