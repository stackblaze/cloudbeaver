package io.stackblaze.dbeaver.ext.messaging.kafka;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.exec.DBCException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Reads the newest messages of a topic across its partitions.
 *
 * Kafka can only be read forwards, and each partition has its own end. So every
 * partition is read in windows that move backwards from its end: first a small
 * one everywhere, then further back only where older messages may still belong
 * to the newest ones. That avoids reading "count" messages from every one of
 * many partitions.
 *
 * "Newest" goes by message time. Producers may set that time themselves; if they
 * go backwards within a partition, the last messages of the partition win.
 */
final class KafkaNewestMessages {

    private static final Duration POLL = Duration.ofMillis(500);
    private static final int MIN_WINDOW = 10;

    /** The part of a partition that is not read yet: [begin, end). */
    private static final class Unread {
        private final long begin;
        private long end;
        private long windowStart;
        private long oldestTimestamp;

        private Unread(long begin, long end) {
            this.begin = begin;
            this.end = end;
        }
    }

    private final Consumer<byte[], byte[]> consumer;
    private final String topic;
    private final Duration timeout;
    private final BooleanSupplier cancelled;

    KafkaNewestMessages(
        @NotNull Consumer<byte[], byte[]> consumer,
        @NotNull String topic,
        @NotNull Duration timeout,
        @NotNull BooleanSupplier cancelled
    ) {
        this.consumer = consumer;
        this.topic = topic;
        this.timeout = timeout;
        this.cancelled = cancelled;
    }

    /** At most count messages, newest first. */
    @NotNull
    Collection<KafkaMessage> read(int count) throws DBException {
        long deadline = System.nanoTime() + timeout.toNanos();
        TreeSet<KafkaMessage> newest = new TreeSet<>(KafkaMessage.NEWEST_FIRST);
        Map<TopicPartition, Unread> unread = findUnread(deadline);
        long window = Math.max(MIN_WINDOW, Math.ceilDiv(count, Math.max(1, unread.size())));
        while (!unread.isEmpty()) {
            for (Unread part : unread.values()) {
                part.windowStart = Math.max(part.begin, part.end - window);
                part.oldestTimestamp = Long.MAX_VALUE;
            }
            readWindows(unread, newest, count, deadline);
            unread.values().removeIf(part -> {
                part.end = part.windowStart;
                return part.end == part.begin
                    || newest.size() == count && part.oldestTimestamp <= newest.last().timestamp();
            });
            // Compaction leaves gaps, so a window can hold few messages or none.
            window *= 2;
        }
        return newest;
    }

    @NotNull
    private Map<TopicPartition, Unread> findUnread(long deadline) throws DBException {
        List<PartitionInfo> partitions = consumer.partitionsFor(topic, remaining(deadline));
        if (partitions == null || partitions.isEmpty()) {
            throw new DBCException("Topic '" + topic + "' does not exist any more");
        }
        List<TopicPartition> readable = new ArrayList<>(partitions.size());
        for (PartitionInfo partition : partitions) {
            // Asking for a partition without a leader would block the whole read until it times out.
            if (partition.leader() != null && !partition.leader().isEmpty()) {
                readable.add(new TopicPartition(topic, partition.partition()));
            }
        }
        if (readable.isEmpty()) {
            throw new DBCException("No partition of topic '" + topic + "' has a leader, so it cannot be read now");
        }
        Map<TopicPartition, Long> begins = consumer.beginningOffsets(readable, remaining(deadline));
        Map<TopicPartition, Long> ends = consumer.endOffsets(readable, remaining(deadline));
        Map<TopicPartition, Unread> unread = new HashMap<>();
        for (TopicPartition partition : readable) {
            if (ends.get(partition) > begins.get(partition)) {
                unread.put(partition, new Unread(begins.get(partition), ends.get(partition)));
            }
        }
        return unread;
    }

    /** Reads [windowStart, end) of every given partition. */
    private void readWindows(
        @NotNull Map<TopicPartition, Unread> parts,
        @NotNull TreeSet<KafkaMessage> newest,
        int count,
        long deadline
    ) throws DBException {
        consumer.assign(parts.keySet());
        // Partitions stay paused from the window before, even when assigned again.
        consumer.resume(parts.keySet());
        parts.forEach((partition, part) -> consumer.seek(partition, part.windowStart));
        List<TopicPartition> open = new ArrayList<>(parts.keySet());
        while (!open.isEmpty()) {
            ConsumerRecords<byte[], byte[]> records = consumer.poll(min(POLL, remaining(deadline)));
            for (ConsumerRecord<byte[], byte[]> record : records) {
                Unread part = parts.get(new TopicPartition(record.topic(), record.partition()));
                if (record.offset() < part.end) {
                    part.oldestTimestamp = Math.min(part.oldestTimestamp, record.timestamp());
                    keepNewest(newest, record, count);
                }
            }
            // The position, not the last message seen: a window can end in a
            // gap or in transaction markers, which are never delivered.
            List<TopicPartition> done = new ArrayList<>();
            for (TopicPartition partition : open) {
                if (consumer.position(partition, remaining(deadline)) >= parts.get(partition).end) {
                    done.add(partition);
                }
            }
            consumer.pause(done);
            open.removeAll(done);
        }
    }

    private static void keepNewest(
        @NotNull TreeSet<KafkaMessage> newest,
        @NotNull ConsumerRecord<byte[], byte[]> record,
        int count
    ) {
        if (newest.size() == count && record.timestamp() < newest.last().timestamp()) {
            return;
        }
        newest.add(KafkaMessage.of(record));
        if (newest.size() > count) {
            newest.pollLast();
        }
    }

    /** Time left, or an error: half of the answer would look like all of it. */
    @NotNull
    private Duration remaining(long deadline) throws DBException {
        if (cancelled.getAsBoolean()) {
            throw new DBCException("Reading topic '" + topic + "' was cancelled");
        }
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) {
            throw new DBCException("Reading topic '" + topic + "' took longer than " + timeout.toSeconds()
                + " seconds. Show fewer rows to read less.");
        }
        return Duration.ofNanos(nanos);
    }

    @NotNull
    private static Duration min(@NotNull Duration a, @NotNull Duration b) {
        return a.compareTo(b) < 0 ? a : b;
    }
}
