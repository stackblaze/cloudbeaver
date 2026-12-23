package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.stackblaze.dbeaver.ext.messaging.model.MessageContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

public class RabbitQueueFiguresTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "{'name':'q','type':'quorum','state':'running'}",
        "{'name':'q','type':'quorum','delivery_limit':20}",
        // The policy says unlimited, but the queue was declared with a limit, which wins.
        "{'name':'q','type':'quorum','delivery_limit':5,'effective_policy_definition':{'delivery-limit':-1}}",
        "{'name':'q','type':'stream','state':'running'}",
        "{'name':'q','type':'some_plugin_queue'}",
        "{'name':'q'}",
        "{'name':'q','type':'classic','exclusive':true}"
    })
    public void offersNoMessagesWherePeekingIsNotSafe(String queue) {
        assertFalse(RabbitQueue.of(null, json(queue)) instanceof MessageContainer);
    }

    @Test
    public void offersMessagesOfClassicQueues() {
        RabbitQueue queue = RabbitQueue.of(null, json(
            "{'name':'q','type':'classic','state':'running','exclusive':false,"
                + "'messages_ready':3,'messages_unacknowledged':1,'consumers':2}"));
        assertInstanceOf(MessageContainer.class, queue);
        assertEquals(3L, queue.getMessagesReady());
        assertEquals(1L, queue.getMessagesUnacked());
        assertEquals(2L, queue.getConsumers());
    }

    @Test
    public void offersMessagesOfQuorumQueuesWithoutDeliveryLimit() {
        RabbitQueueFigures queue = quorum(32, 1000);
        assertNull(queue.peekRefusal());
        assertNull(queue.peekRefusalNow());
        // Taking only the ten the grid wants would move them behind the others.
        assertEquals(32, queue.peekCount(10));
    }

    @Test
    public void doesNotReorderLongQuorumQueues() {
        assertNotNull(quorum(33, 1000).peekRefusalNow());
        assertNotNull(quorum(2, 100L * 1024 * 1024).peekRefusalNow());
        assertNull(figures(1000, 1000).peekRefusalNow());
    }

    @Test
    public void newQueueHasNoFiguresYet() {
        RabbitQueue queue = RabbitQueue.of(null, json("{'name':'q','type':'classic'}"));
        assertNull(queue.getMessagesReady());
        assertEquals(50, queue.getFigures().peekCount(50));
    }

    @Test
    public void takesFewerMessagesWhenTheyAreLarge() {
        // 100 messages of 8 MB.
        assertEquals(4, figures(100, 800L * 1024 * 1024).peekCount(200));
        // One message can be larger than the limit, and is still shown.
        assertEquals(1, figures(10, 1000L * 1024 * 1024).peekCount(200));
        assertEquals(200, figures(1_000_000, 100_000_000).peekCount(5000));
        assertEquals(20, figures(1_000_000, 100_000_000).peekCount(20));
    }

    private static RabbitQueueFigures quorum(long ready, long bytes) {
        return RabbitQueueFigures.of(json("{'type':'quorum','delivery_limit':'unlimited','messages_ready':" + ready
            + ",'message_bytes_ready':" + bytes + "}"));
    }

    private static RabbitQueueFigures figures(long ready, long bytes) {
        return RabbitQueueFigures.of(json(
            "{'type':'classic','messages_ready':" + ready + ",'message_bytes_ready':" + bytes + "}"));
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
