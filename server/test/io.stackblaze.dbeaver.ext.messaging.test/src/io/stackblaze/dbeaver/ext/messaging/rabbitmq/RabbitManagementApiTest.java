package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.jkiss.dbeaver.DBException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class RabbitManagementApiTest {

    private final List<String> requests = new ArrayList<>();
    private HttpServer server;
    private RabbitManagementApi api;
    private int status = 200;
    private String answer = "{}";

    @BeforeEach
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                + (body.isEmpty() ? "" : " " + body));
            assertEquals("Basic dGVuYW50OnDDpHNz", exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        api = api(server.getAddress().getPort());
    }

    @AfterEach
    public void stop() {
        api.close();
        server.stop(0);
    }

    private static RabbitManagementApi api(int port) {
        return new RabbitManagementApi("127.0.0.1", port, "tenant", "p\u00e4ss");
    }

    @Test
    public void peekPutsTheMessagesBack() throws DBException {
        answer = "[]";
        api.peek("/", "a/b c+d%", 20, 100);
        assertEquals(List.of("POST /api/queues/%2F/a%2Fb%20c%2Bd%25/get "
            + "{\"ackmode\":\"ack_requeue_true\",\"count\":20,\"encoding\":\"base64\",\"truncate\":100}"), requests);
    }

    @Test
    public void readsAllPagesUpToTheLimit() throws DBException {
        answer = "{\"page_count\":3,\"items\":[{\"name\":\"a\"},{\"name\":\"b\"}]}";
        assertEquals(6, api.queues("shop", 100).size());
        assertEquals(3, requests.size());
        assertEquals("GET /api/queues/shop", requests.getFirst());
        assertEquals(3, api.queues("shop", 3).size());
        assertEquals(5, requests.size());
    }

    @Test
    public void deletedQueueIsNull() throws DBException {
        status = 404;
        answer = "{\"error\":\"Object Not Found\",\"reason\":\"Not Found\"}";
        assertNull(api.queue("/", "gone"));
        assertTrue(assertThrows(DBException.class, () -> api.queues("gone", 1)).getMessage().contains("'gone'"));
    }

    @Test
    public void errorsCarryTheReason() {
        status = 400;
        answer = "{\"error\":\"bad_request\",\"reason\":\"405 RESOURCE_LOCKED\"}";
        assertEquals("RabbitMQ management API answered 400: 405 RESOURCE_LOCKED",
            assertThrows(DBException.class, () -> api.peek("/", "q", 1, 1)).getMessage());
        status = 401;
        assertTrue(assertThrows(DBException.class, () -> api.overview()).getMessage().contains("refused the login"));
    }

    @Test
    public void amqpPortIsExplained() throws Exception {
        try (ServerSocket amqp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            // What RabbitMQ answers on 5672 to anything that is not AMQP.
            CompletableFuture<Void> broker = CompletableFuture.runAsync(() -> {
                try (Socket socket = amqp.accept()) {
                    socket.getInputStream().read();
                    socket.getOutputStream().write(new byte[]{'A', 'M', 'Q', 'P', 0, 0, 9, 1});
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            RabbitManagementApi wrong = api(amqp.getLocalPort());
            try {
                assertTrue(assertThrows(DBException.class, wrong::overview).getMessage().contains("15672"));
            } finally {
                wrong.close();
            }
            broker.join();
        }
    }

    @Test
    public void messageBecomesARow() {
        JsonArray messages = JsonParser.parseString("""
            [{"payload_bytes":5,"redelivered":true,"exchange":"","routing_key":"q","message_count":1,
              "properties":{"delivery_mode":2,"headers":{"x":1}},"payload":"aGVsbG8=","payload_encoding":"base64"},
             {"payload_bytes":900,"redelivered":false,"exchange":"e","routing_key":"","message_count":0,
              "properties":[],"payload":"/w==","payload_encoding":"base64"}]
            """).getAsJsonArray();
        assertEquals(Arrays.asList(1, "", "q", "hello", 5L, "{\"x\":1}", "{\"delivery_mode\":2}", true),
            Arrays.asList(row(1, messages)));
        assertEquals(Arrays.asList(2, "e", "", "0xff \u2026 [cut: first 1 of 900 bytes]", 900L, null, null, false),
            Arrays.asList(row(2, messages)));
    }

    private static Object[] row(int position, JsonArray messages) {
        JsonObject message = messages.get(position - 1).getAsJsonObject();
        return RabbitMessage.toRow(position, message);
    }
}
