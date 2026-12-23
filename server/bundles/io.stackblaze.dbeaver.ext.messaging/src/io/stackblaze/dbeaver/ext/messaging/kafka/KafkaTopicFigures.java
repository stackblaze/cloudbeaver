package io.stackblaze.dbeaver.ext.messaging.kafka;

import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Map;

/**
 * What the navigator shows about a topic.
 *
 * @param copies        brokers that store each partition
 * @param messages      distance between first and last offsets, null when a partition could not be asked
 * @param missingCopies partitions with a copy that is not in sync
 * @param offline       partitions without a leader
 */
record KafkaTopicFigures(int partitions, int copies, @Nullable Long messages, int missingCopies, int offline) {

    @NotNull
    static KafkaTopicFigures of(
        @NotNull TopicDescription topic,
        @NotNull Map<TopicPartition, Long> firstOffsets,
        @NotNull Map<TopicPartition, Long> nextOffsets
    ) {
        int copies = 0;
        int missingCopies = 0;
        int offline = 0;
        long messages = 0;
        boolean allCounted = true;
        for (TopicPartitionInfo partition : topic.partitions()) {
            copies = Math.max(copies, partition.replicas().size());
            if (partition.isr().size() < partition.replicas().size()) {
                missingCopies++;
            }
            if (!hasLeader(partition)) {
                offline++;
            }
            TopicPartition key = new TopicPartition(topic.name(), partition.partition());
            Long first = firstOffsets.get(key);
            Long next = nextOffsets.get(key);
            if (first == null || next == null) {
                allCounted = false;
            } else {
                messages += Math.max(0, next - first);
            }
        }
        return new KafkaTopicFigures(
            topic.partitions().size(), copies, allCounted ? messages : null, missingCopies, offline);
    }

    static boolean hasLeader(@NotNull TopicPartitionInfo partition) {
        return partition.leader() != null && !partition.leader().isEmpty();
    }
}
