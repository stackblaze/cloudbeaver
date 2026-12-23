package io.stackblaze.dbeaver.ext.messaging.kafka;

import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class KafkaTopicFiguresTest {

    private static final Node A = new Node(0, "a", 9092);
    private static final Node B = new Node(1, "b", 9092);
    private static final TopicPartition P0 = new TopicPartition("orders", 0);
    private static final TopicPartition P1 = new TopicPartition("orders", 1);

    @Test
    public void sumsMessagesAndFindsMissingCopies() {
        TopicDescription topic = new TopicDescription("orders", false, List.of(
            new TopicPartitionInfo(0, A, List.of(A, B), List.of(A, B)),
            new TopicPartitionInfo(1, B, List.of(A, B), List.of(B))));

        // Retention already deleted the first 100 messages of partition 0.
        assertEquals(new KafkaTopicFigures(2, 2, 57L, 1, 0),
            KafkaTopicFigures.of(topic, Map.of(P0, 100L, P1, 0L), Map.of(P0, 150L, P1, 7L)));
    }

    @Test
    public void doesNotCallAPartialCountTheNumberOfMessages() {
        TopicDescription topic = new TopicDescription("orders", false, List.of(
            new TopicPartitionInfo(0, A, List.of(A), List.of(A)),
            new TopicPartitionInfo(1, null, List.of(B), List.of())));

        assertEquals(new KafkaTopicFigures(2, 1, null, 1, 1),
            KafkaTopicFigures.of(topic, Map.of(P0, 0L), Map.of(P0, 150L)));
    }
}
