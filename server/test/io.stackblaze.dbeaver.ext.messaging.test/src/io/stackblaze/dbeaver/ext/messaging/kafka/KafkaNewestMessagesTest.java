package io.stackblaze.dbeaver.ext.messaging.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.jkiss.dbeaver.DBException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class KafkaNewestMessagesTest {

    private static final String TOPIC = "orders";
    private static final Node BROKER = new Node(0, "broker", 9092);

    /** A topic kept in a list. The stock mock forgets records once they are polled, a topic does not. */
    private static class FakeTopic extends MockConsumer<byte[], byte[]> {
        private final List<ConsumerRecord<byte[], byte[]>> log = new ArrayList<>();
        private final Map<TopicPartition, Long> begins = new HashMap<>();
        private final Map<TopicPartition, Long> ends = new HashMap<>();
        private final List<PartitionInfo> partitions = new ArrayList<>();
        private int delivered;

        private FakeTopic() {
            super("earliest");
        }

        private void partition(int partition, long begin, long end) {
            begins.put(new TopicPartition(TOPIC, partition), begin);
            ends.put(new TopicPartition(TOPIC, partition), end);
            partitions.add(info(partition, BROKER));
            updatePartitions(TOPIC, partitions);
            updateBeginningOffsets(begins);
            updateEndOffsets(ends);
        }

        private void partitionWithoutLeader(int partition) {
            partitions.add(info(partition, Node.noNode()));
            updatePartitions(TOPIC, partitions);
        }

        private static PartitionInfo info(int partition, Node leader) {
            return new PartitionInfo(TOPIC, partition, leader, new Node[]{BROKER}, new Node[]{BROKER});
        }

        private void message(int partition, long offset, long timestamp) {
            log.add(new ConsumerRecord<>(TOPIC, partition, offset, timestamp, TimestampType.CREATE_TIME, 1, 1,
                new byte[]{'k'}, new byte[]{'v'}, new RecordHeaders(), Optional.empty()));
        }

        @Override
        public synchronized ConsumerRecords<byte[], byte[]> poll(Duration timeout) {
            Map<TopicPartition, List<ConsumerRecord<byte[], byte[]>>> found = new HashMap<>();
            for (TopicPartition partition : assignment()) {
                if (paused().contains(partition)) {
                    continue;
                }
                List<ConsumerRecord<byte[], byte[]>> records = log.stream()
                    .filter(r -> r.partition() == partition.partition() && r.offset() >= position(partition))
                    .toList();
                delivered += records.size();
                found.put(partition, records);
                // Like the real consumer, the position passes gaps at the end.
                seek(partition, ends.get(partition));
            }
            return new ConsumerRecords<>(found, Map.of());
        }

        private Collection<KafkaMessage> newest(int count) throws DBException {
            return new KafkaNewestMessages(this, TOPIC, Duration.ofSeconds(5), () -> false).read(count);
        }
    }

    @Test
    public void mergesPartitionsByTime() throws DBException {
        FakeTopic topic = new FakeTopic();
        topic.partition(0, 0, 3);
        topic.partition(1, 5, 7);
        topic.message(0, 0, 10);
        topic.message(0, 1, 30);
        topic.message(0, 2, 50);
        topic.message(1, 5, 20);
        topic.message(1, 6, 40);

        assertEquals(List.of("0:2", "1:6", "0:1"), positions(topic.newest(3)));
        assertEquals(List.of("0:2", "1:6", "0:1", "1:5", "0:0"), positions(topic.newest(200)));
    }

    @Test
    public void goesFurtherBackOnlyWhereTheNewestMessagesAre() throws DBException {
        FakeTopic topic = new FakeTopic();
        topic.partition(0, 0, 1000);
        topic.partition(1, 0, 1000);
        for (int i = 0; i < 1000; i++) {
            topic.message(0, i, i);
            topic.message(1, i, 5000 + i);
        }

        List<String> positions = positions(topic.newest(100));

        assertEquals(100, positions.size());
        assertEquals("1:999", positions.getFirst());
        assertEquals("1:900", positions.getLast());
        assertTrue(topic.delivered < 500, "read " + topic.delivered + " messages to show 100");
    }

    @Test
    public void findsMessagesBehindCompactionGaps() throws DBException {
        FakeTopic topic = new FakeTopic();
        topic.partition(0, 0, 100_000);
        topic.message(0, 3, 1);
        topic.message(0, 70_000, 2);

        assertEquals(List.of("0:70000", "0:3"), positions(topic.newest(10)));
    }

    @Test
    public void readsWithoutGroupAndCommits() throws DBException {
        FakeTopic topic = new FakeTopic();
        topic.partition(0, 0, 1);
        topic.message(0, 0, 1);

        topic.newest(10);

        assertTrue(topic.subscription().isEmpty());
        assertTrue(topic.committed(topic.assignment()).isEmpty());
    }

    @Test
    public void skipsPartitionsWithoutLeader() throws DBException {
        FakeTopic topic = new FakeTopic();
        topic.partition(0, 0, 1);
        topic.message(0, 0, 1);
        topic.partitionWithoutLeader(1);
        assertEquals(List.of("0:0"), positions(topic.newest(10)));

        FakeTopic offline = new FakeTopic();
        offline.partitionWithoutLeader(0);
        assertThrows(DBException.class, () -> offline.newest(10));
    }

    @Test
    public void emptyTopicHasNoMessages() throws DBException {
        FakeTopic topic = new FakeTopic();
        topic.partition(0, 7, 7);
        assertTrue(topic.newest(10).isEmpty());
    }

    @Test
    public void stopsAtTheTimeLimitAndOnCancel() {
        FakeTopic stuck = new FakeTopic() {
            @Override
            public synchronized ConsumerRecords<byte[], byte[]> poll(Duration timeout) {
                return ConsumerRecords.empty();
            }
        };
        stuck.partition(0, 0, 10);

        DBException late = assertThrows(DBException.class, () ->
            new KafkaNewestMessages(stuck, TOPIC, Duration.ofMillis(50), () -> false).read(10));
        assertTrue(late.getMessage().contains("took longer"), late.getMessage());
        DBException cancelled = assertThrows(DBException.class, () ->
            new KafkaNewestMessages(stuck, TOPIC, Duration.ofMinutes(1), () -> true).read(10));
        assertTrue(cancelled.getMessage().contains("cancelled"), cancelled.getMessage());
    }

    @Test
    public void showsTombstonesHeadersAndMissingTime() {
        RecordHeaders headers = new RecordHeaders();
        headers.add("trace", new byte[]{'a'});
        headers.add("trace", new byte[]{0});
        Object[] row = KafkaMessage.of(new ConsumerRecord<>(TOPIC, 2, 9, -1, TimestampType.NO_TIMESTAMP_TYPE, 1, 0,
            new byte[]{'k'}, null, headers, Optional.empty())).toRow();

        assertEquals(Arrays.asList(2, 9L, null, "k", null, "trace=a, trace=0x00", null), Arrays.asList(row));
    }

    private static List<String> positions(Collection<KafkaMessage> messages) {
        return messages.stream().map(m -> m.partition() + ":" + m.offset()).toList();
    }
}
