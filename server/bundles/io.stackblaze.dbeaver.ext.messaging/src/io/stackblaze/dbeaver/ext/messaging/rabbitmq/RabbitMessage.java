package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.stackblaze.dbeaver.ext.messaging.model.MessageContainer.Column;
import io.stackblaze.dbeaver.ext.messaging.model.PayloadText;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Turns a message of the management API into a grid row. */
final class RabbitMessage {

    static final List<Column> COLUMNS = List.of(
        Column.number("position"),
        Column.text("exchange"),
        Column.text("routing_key"),
        Column.text("payload"),
        Column.number("payload_bytes"),
        Column.text("headers"),
        Column.text("properties"),
        Column.flag("redelivered")
    );

    private RabbitMessage() {
    }

    /** @param position place in the queue, 1 is the message the next consumer gets */
    @NotNull
    static Object[] toRow(int position, @NotNull JsonObject message) {
        long size = message.get("payload_bytes").getAsLong();
        byte[] payload = Base64.getDecoder().decode(message.get("payload").getAsString());
        JsonElement headers = null;
        JsonElement properties = message.get("properties");
        // Erlang cannot tell an empty object from an empty list: no properties arrive as [].
        if (properties instanceof JsonObject object) {
            headers = object.remove("headers");
        }
        return new Object[]{
            position,
            message.get("exchange").getAsString(),
            message.get("routing_key").getAsString(),
            PayloadText.of(payload, size),
            size,
            json(headers),
            json(properties),
            // Whether it was delivered before this peek, which marks it for the next one.
            message.get("redelivered").getAsBoolean()
        };
    }

    @Nullable
    private static String json(@Nullable JsonElement value) {
        return value instanceof JsonObject object && !object.isEmpty()
            ? PayloadText.of(object.toString().getBytes(StandardCharsets.UTF_8))
            : null;
    }
}
