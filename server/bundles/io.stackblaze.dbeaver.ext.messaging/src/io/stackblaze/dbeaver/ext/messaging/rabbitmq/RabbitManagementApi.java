package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The few calls of RabbitMQ's management HTTP API the driver needs. The API
 * lists queues, which AMQP cannot, and peeks at messages exactly as RabbitMQ's
 * own management UI does, so one plain HTTP client covers everything.
 */
final class RabbitManagementApi {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final int REQUEST_TIMEOUT_SECONDS = 20;
    /** The largest page the API accepts. */
    private static final int PAGE_SIZE = 500;
    private static final String QUEUE_COLUMNS =
        "name,type,state,exclusive,delivery_limit,messages_ready,messages_unacknowledged,message_bytes_ready,consumers";

    private final HttpClient client;
    private final String baseUrl;
    private final String authorization;

    RabbitManagementApi(@NotNull String host, int port, @NotNull String user, @NotNull String password) {
        baseUrl = "http://" + host + ":" + port + "/api/";
        authorization = "Basic " + Base64.getEncoder().encodeToString(
            (user + ":" + password).getBytes(StandardCharsets.UTF_8));
        client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    }

    void close() {
        client.shutdownNow();
    }

    @NotNull
    JsonObject overview() throws DBException {
        return found(get("overview"), "overview").getAsJsonObject();
    }

    /** Virtual hosts the user may see. */
    @NotNull
    List<String> virtualHosts() throws DBException {
        List<String> names = new ArrayList<>();
        for (JsonElement virtualHost : found(get("vhosts?columns=name"), "virtual hosts").getAsJsonArray()) {
            names.add(virtualHost.getAsJsonObject().get("name").getAsString());
        }
        return names;
    }

    /** Queues by name, at most max. */
    @NotNull
    List<JsonObject> queues(@NotNull String virtualHost, int max) throws DBException {
        List<JsonObject> queues = new ArrayList<>();
        int pages = 1;
        for (int page = 1; page <= pages && queues.size() < max; page++) {
            JsonObject answer = found(
                get("queues/" + encode(virtualHost) + "?page=" + page + "&page_size=" + PAGE_SIZE
                    + "&sort=name&columns=" + QUEUE_COLUMNS),
                "virtual host '" + virtualHost + "'").getAsJsonObject();
            pages = answer.get("page_count").getAsInt();
            for (JsonElement queue : answer.getAsJsonArray("items")) {
                if (queues.size() < max) {
                    queues.add(queue.getAsJsonObject());
                }
            }
        }
        return queues;
    }

    /** The queue, or null when it does not exist (any more). */
    @Nullable
    JsonObject queue(@NotNull String virtualHost, @NotNull String name) throws DBException {
        JsonElement queue = get(queuePath(virtualHost, name) + "?columns=" + QUEUE_COLUMNS);
        return queue == null ? null : queue.getAsJsonObject();
    }

    /**
     * Takes up to count messages from the head of the queue and puts them back
     * ("Nack message requeue true" in the management UI). They return marked
     * as redelivered.
     */
    @NotNull
    JsonArray peek(
        @NotNull String virtualHost,
        @NotNull String name,
        int count,
        int maxPayloadBytes
    ) throws DBException {
        JsonObject body = new JsonObject();
        body.addProperty("ackmode", "ack_requeue_true");
        body.addProperty("count", count);
        // Not "auto": it decides after cutting the payload, and a cut inside a
        // character makes text look binary.
        body.addProperty("encoding", "base64");
        body.addProperty("truncate", maxPayloadBytes);
        HttpRequest.Builder request = request(queuePath(virtualHost, name) + "/get")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        return found(send(request), "queue '" + name + "'").getAsJsonArray();
    }

    @NotNull
    private static String queuePath(@NotNull String virtualHost, @NotNull String name) {
        return "queues/" + encode(virtualHost) + "/" + encode(name);
    }

    /** One path segment: the default virtual host is "/", and queue names may hold anything. */
    @NotNull
    private static String encode(@NotNull String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @NotNull
    private static JsonElement found(@Nullable JsonElement answer, @NotNull String what) throws DBException {
        if (answer == null) {
            throw new DBException("RabbitMQ does not know the " + what);
        }
        return answer;
    }

    @Nullable
    private JsonElement get(@NotNull String path) throws DBException {
        return send(request(path));
    }

    @NotNull
    private HttpRequest.Builder request(@NotNull String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Authorization", authorization);
    }

    /** The answer, or null for 404. */
    @Nullable
    private JsonElement send(@NotNull HttpRequest.Builder request) throws DBException {
        // Waiting on the future bounds the whole exchange. The timeout of an
        // HttpRequest ends with the headers and would let a stalled body hang.
        CompletableFuture<HttpResponse<String>> exchange =
            client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> response;
        try {
            response = exchange.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw new DBException(
                "RabbitMQ management API did not answer within " + REQUEST_TIMEOUT_SECONDS + " seconds", e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new DBException("Reading from RabbitMQ was cancelled", e);
        } catch (ExecutionException e) {
            throw new DBException("Cannot reach the RabbitMQ management API at " + baseUrl
                + " (its default port is 15672; 5672 is AMQP and does not speak HTTP): " + e.getCause(), e.getCause());
        }
        if (response.statusCode() == 404) {
            return null;
        }
        if (response.statusCode() == 401) {
            // RabbitMQ gives the same bare "Not_Authorized" for all of these.
            throw new DBException("RabbitMQ refused the login: wrong user or password, "
                + "or the user has no management tag");
        }
        if (response.statusCode() != 200) {
            throw new DBException("RabbitMQ management API answered " + response.statusCode()
                + reason(response.body()));
        }
        try {
            return JsonParser.parseString(response.body());
        } catch (JsonParseException e) {
            throw new DBException("The answer of " + baseUrl + " is not from a RabbitMQ management API", e);
        }
    }

    /** RabbitMQ explains errors as {"error": ..., "reason": ...}. */
    @NotNull
    private static String reason(@NotNull String body) {
        try {
            if (JsonParser.parseString(body) instanceof JsonObject error && error.has("reason")) {
                JsonElement reason = error.get("reason");
                return ": " + (reason.isJsonPrimitive() ? reason.getAsString() : reason.toString());
            }
        } catch (JsonParseException e) {
            // Not RabbitMQ's own error page, the status has to do.
        }
        return "";
    }
}
