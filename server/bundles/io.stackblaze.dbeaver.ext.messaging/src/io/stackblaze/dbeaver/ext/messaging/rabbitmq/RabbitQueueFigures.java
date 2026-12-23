package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * What the management API tells about a queue. RabbitMQ counts every few
 * seconds, so a queue that was just created has no figures yet (null).
 *
 * @param exclusive     only the connection that declared the queue may use it
 * @param deliveryLimit of a quorum queue: "unlimited" or a number. This is the
 *                      limit the running queue enforces, whether it comes from
 *                      a policy, an operator policy, an argument or the
 *                      default. The effective_policy_definition of the API is
 *                      not: an argument of the queue can win over it.
 * @param readyBytes    size of the payloads that are ready
 */
record RabbitQueueFigures(
    @NotNull String type,
    @Nullable String state,
    boolean exclusive,
    @Nullable String deliveryLimit,
    @Nullable Long messagesReady,
    @Nullable Long messagesUnacked,
    @Nullable Long readyBytes,
    @Nullable Long consumers
) {
    /** The most messages one look takes out of a classic queue. */
    static final int MAX_PEEK = 200;

    /**
     * The same for a quorum queue without a delivery limit. A classic queue
     * puts messages back where they were, this one appends them to its end. So
     * their order only survives when the look takes all of them, and RabbitMQ
     * (4.2) returns more than 32 at once in no order at all.
     */
    static final int MAX_QUORUM_PEEK = 32;

    private static final String QUORUM = "quorum";
    private static final String UNLIMITED = "unlimited";

    /**
     * The API holds all messages of one peek in the broker's memory, whole,
     * even when it is asked to cut them. A look at a queue of very large
     * messages must not push a small broker over its memory limit.
     */
    private static final long MAX_PEEK_BYTES = 32L * 1024 * 1024;

    @NotNull
    static RabbitQueueFigures of(@NotNull JsonObject queue) {
        JsonElement type = queue.get("type");
        JsonElement state = queue.get("state");
        JsonElement exclusive = queue.get("exclusive");
        JsonElement deliveryLimit = queue.get("delivery_limit");
        return new RabbitQueueFigures(
            type == null ? "unknown" : type.getAsString(),
            state == null ? null : state.getAsString(),
            exclusive != null && exclusive.getAsBoolean(),
            deliveryLimit == null || deliveryLimit.isJsonNull() ? null : deliveryLimit.getAsString(),
            number(queue, "messages_ready"),
            number(queue, "messages_unacknowledged"),
            number(queue, "message_bytes_ready"),
            number(queue, "consumers"));
    }

    @Nullable
    private static Long number(@NotNull JsonObject queue, @NotNull String name) {
        JsonElement value = queue.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsLong();
    }

    /** Why the messages are not shown, or null when looking at them loses none. */
    @Nullable
    String peekRefusal() {
        return switch (type) {
            case "classic" -> exclusive
                ? "The queue is exclusive: only the connection that declared it can read its messages."
                : null;
            case QUORUM -> quorumRefusal();
            case "stream" -> "Messages of streams are not shown: the management API cannot read them.";
            default -> "Messages of " + type + " queues are not shown: it is not known that looking at them is safe.";
        };
    }

    @Nullable
    private String quorumRefusal() {
        if (UNLIMITED.equals(deliveryLimit)) {
            return null;
        }
        if (deliveryLimit == null) {
            return "RabbitMQ has not reported the delivery limit of this quorum queue yet. Its messages are only "
                + "shown when there is none. Refresh in a few seconds.";
        }
        return "Messages of this quorum queue are not shown. RabbitMQ can only hand them out and put them back, "
            + "which counts toward the queue's delivery limit (" + deliveryLimit + "). A message over the limit is "
            + "dropped or dead-lettered, so looking at it often enough would remove it. A policy with delivery-limit "
            + "-1 (no limit) makes the messages viewable, unless the queue was declared with an x-delivery-limit.";
    }

    /**
     * Why the messages cannot be shown right now, or null. Unlike
     * {@link #peekRefusal()} this changes with every message, so the Data tab
     * stays and tells it.
     */
    @Nullable
    String peekRefusalNow() {
        if (!isQuorum() || messagesReady != null && messagesReady <= MAX_QUORUM_PEEK
            && readyBytes != null && readyBytes <= MAX_PEEK_BYTES) {
            return null;
        }
        return "Messages of a quorum queue are only shown while at most " + MAX_QUORUM_PEEK + " are ready (and "
            + MAX_PEEK_BYTES / (1024 * 1024) + " MB in total). RabbitMQ puts them back at the end of the queue, so "
            + "looking at a part of a longer queue would change the order of its messages.";
    }

    boolean isQuorum() {
        return QUORUM.equals(type);
    }

    /** The most messages one look can show. */
    int maxPeek() {
        return isQuorum() ? MAX_QUORUM_PEEK : MAX_PEEK;
    }

    /** How many messages to take when the grid wants this many. */
    int peekCount(long wanted) {
        if (isQuorum()) {
            // All of them, however few the grid shows: the rest would move to the front.
            return MAX_QUORUM_PEEK;
        }
        long count = Math.min(wanted, MAX_PEEK);
        if (readyBytes != null && messagesReady != null && readyBytes > MAX_PEEK_BYTES && messagesReady > 0) {
            long average = Math.max(1, readyBytes / messagesReady);
            count = Math.min(count, Math.max(1, MAX_PEEK_BYTES / average));
        }
        return (int) count;
    }
}
