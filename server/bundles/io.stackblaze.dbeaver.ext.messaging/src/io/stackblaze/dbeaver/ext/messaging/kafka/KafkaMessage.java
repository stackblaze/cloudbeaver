package io.stackblaze.dbeaver.ext.messaging.kafka;

import io.stackblaze.dbeaver.ext.messaging.model.PayloadText;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.StringJoiner;

/**
 * One message as the grid shows it. The raw bytes are not kept, so large values do not pile up in memory.
 *
 * @param valueBytes size of the whole value, null for a message without one (a tombstone)
 */
record KafkaMessage(
    int partition,
    long offset,
    long timestamp,
    @Nullable String key,
    @Nullable String value,
    @Nullable String headers,
    @Nullable Integer valueBytes
) {
    static final Comparator<KafkaMessage> NEWEST_FIRST = Comparator
        .comparingLong(KafkaMessage::timestamp).reversed()
        .thenComparingInt(KafkaMessage::partition)
        .thenComparing(Comparator.comparingLong(KafkaMessage::offset).reversed());

    @NotNull
    static KafkaMessage of(@NotNull ConsumerRecord<byte[], byte[]> record) {
        return new KafkaMessage(
            record.partition(),
            record.offset(),
            record.timestamp(),
            PayloadText.of(record.key()),
            PayloadText.of(record.value()),
            headersText(record),
            record.value() == null ? null : record.value().length);
    }

    @Nullable
    private static String headersText(@NotNull ConsumerRecord<byte[], byte[]> record) {
        StringJoiner text = new StringJoiner(", ").setEmptyValue("");
        for (Header header : record.headers()) {
            text.add(header.key() + "=" + PayloadText.of(header.value()));
        }
        return text.length() == 0 ? null : PayloadText.of(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Values in the order of the grid's columns. */
    @NotNull
    Object[] toRow() {
        return new Object[]{
            partition,
            offset,
            // Topics from before Kafka 0.10 have messages without a time (-1).
            timestamp < 0 ? null : Instant.ofEpochMilli(timestamp).toString(),
            key,
            value,
            headers,
            valueBytes
        };
    }
}
