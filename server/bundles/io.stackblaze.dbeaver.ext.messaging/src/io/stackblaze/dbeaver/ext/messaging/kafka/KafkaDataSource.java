package io.stackblaze.dbeaver.ext.messaging.kafka;

import io.stackblaze.dbeaver.ext.messaging.model.MessagingDataSource;
import io.stackblaze.dbeaver.ext.messaging.model.MessagingDataSourceInfo;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.utils.AppInfoParser;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPDataSourceInfo;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/** A Kafka cluster over PLAINTEXT without authentication. Children are its topics. */
public class KafkaDataSource extends MessagingDataSource {

    private static final Log log = Log.getLog(KafkaDataSource.class);

    private static final int DEFAULT_PORT = 9092;
    private static final int MAX_TOPICS = 1000;

    private final String bootstrap;
    private final Admin admin;
    private final DBPDataSourceInfo info;
    private List<KafkaTopic> topics;

    public KafkaDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container
    ) throws DBException {
        super(container);
        DBPConnectionConfiguration cfg = container.getActualConnectionConfiguration();
        bootstrap = cfg.getHostName() + ":" + CommonUtils.toInt(cfg.getHostPort(), DEFAULT_PORT);

        monitor.subTask("Connect to Kafka " + bootstrap);
        try {
            admin = KafkaClients.admin(bootstrap);
        } catch (KafkaException e) {
            // "Failed to create new KafkaAdminClient" hides the reason, for example an unknown host.
            throw new DBException(
                "Failed to connect to Kafka at " + bootstrap + ": " + CommonUtils.getRootCause(e).getMessage(), e);
        }
        try {
            DescribeClusterResult cluster = admin.describeCluster();
            Collection<Node> brokers = await(cluster.nodes());
            info = new MessagingDataSourceInfo(
                "Kafka",
                "cluster " + await(cluster.clusterId()) + ", brokers: " + brokers.size(),
                "Apache Kafka Java client (Stackblaze)",
                AppInfoParser.getVersion());
        } catch (DBException e) {
            closeClient();
            throw new DBException("Failed to connect to Kafka at " + bootstrap + ": " + e.getMessage(), e);
        }
    }

    @NotNull
    String getBootstrap() {
        return bootstrap;
    }

    @NotNull
    @Override
    public DBPDataSourceInfo getInfo() {
        return info;
    }

    @NotNull
    @Override
    protected String getBrowsingHint() {
        return "Kafka has no query language. Open a topic in the navigator: its Data tab shows the newest messages.";
    }

    @Override
    protected void closeClient() {
        admin.close(Duration.ZERO);
    }

    /** Topics by name, without the ones Kafka keeps for itself (__consumer_offsets and the like). */
    @NotNull
    public synchronized List<KafkaTopic> getTopics(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (topics == null) {
            monitor.subTask("List Kafka topics");
            List<String> names = await(admin.listTopics().names()).stream().sorted().toList();
            if (names.size() > MAX_TOPICS) {
                log.warn("Kafka has " + names.size() + " topics, showing the first " + MAX_TOPICS);
                names = names.subList(0, MAX_TOPICS);
            }
            topics = loadTopics(names);
        }
        return topics;
    }

    /** The topic as it is now, or null when it was deleted. */
    @Nullable
    synchronized KafkaTopic reloadTopic(@NotNull String name) throws DBException {
        List<KafkaTopic> found = loadTopics(List.of(name));
        KafkaTopic fresh = found.isEmpty() ? null : found.getFirst();
        if (topics != null) {
            List<KafkaTopic> updated = new ArrayList<>(topics);
            if (fresh == null) {
                updated.removeIf(topic -> topic.getName().equals(name));
            } else {
                updated.replaceAll(topic -> topic.getName().equals(name) ? fresh : topic);
            }
            topics = updated;
        }
        return fresh;
    }

    @NotNull
    private List<KafkaTopic> loadTopics(@NotNull List<String> names) throws DBException {
        List<TopicDescription> descriptions = new ArrayList<>(names.size());
        Map<String, KafkaFuture<TopicDescription>> described = admin.describeTopics(names).topicNameValues();
        for (String name : names) {
            try {
                descriptions.add(await(described.get(name)));
            } catch (DBException e) {
                // Deleted since it was listed.
                if (!(e.getCause() instanceof UnknownTopicOrPartitionException)) {
                    throw e;
                }
            }
        }

        Map<TopicPartition, OffsetSpec> first = new HashMap<>();
        Map<TopicPartition, OffsetSpec> next = new HashMap<>();
        for (TopicDescription description : descriptions) {
            for (TopicPartitionInfo partition : description.partitions()) {
                // Without a leader nobody can answer, and asking would wait for the whole timeout.
                if (KafkaTopicFigures.hasLeader(partition)) {
                    TopicPartition key = new TopicPartition(description.name(), partition.partition());
                    first.put(key, OffsetSpec.earliest());
                    next.put(key, OffsetSpec.latest());
                }
            }
        }
        // Both requests are on their way before the first answer is awaited.
        ListOffsetsResult firstResult = admin.listOffsets(first);
        ListOffsetsResult nextResult = admin.listOffsets(next);
        Map<TopicPartition, Long> firstOffsets = offsets(firstResult, first.keySet());
        Map<TopicPartition, Long> nextOffsets = offsets(nextResult, next.keySet());

        List<KafkaTopic> result = new ArrayList<>(descriptions.size());
        for (TopicDescription description : descriptions) {
            result.add(new KafkaTopic(
                this, description.name(), KafkaTopicFigures.of(description, firstOffsets, nextOffsets)));
        }
        return result;
    }

    /** Offsets that could be read. One failing partition must not hide the list of topics. */
    @NotNull
    private static Map<TopicPartition, Long> offsets(
        @NotNull ListOffsetsResult result,
        @NotNull Collection<TopicPartition> partitions
    ) throws DBException {
        Map<TopicPartition, Long> offsets = new HashMap<>();
        for (TopicPartition partition : partitions) {
            try {
                offsets.put(partition, result.partitionResult(partition).get().offset());
            } catch (ExecutionException e) {
                log.debug("No offset of " + partition + ": " + e.getCause().getMessage());
            } catch (InterruptedException e) {
                throw interrupted(e);
            }
        }
        return offsets;
    }

    /** Waits for an answer. The admin client ends every call after its own API timeout. */
    private static <T> T await(@NotNull KafkaFuture<T> future) throws DBException {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new DBException(explain(e.getCause()), e.getCause());
        } catch (InterruptedException e) {
            throw interrupted(e);
        }
    }

    @NotNull
    private static DBException interrupted(@NotNull InterruptedException e) {
        Thread.currentThread().interrupt();
        return new DBException("Reading from Kafka was cancelled", e);
    }

    /**
     * A timeout often means that the first contact worked and the next one did
     * not: brokers tell clients which addresses to use, and those may be out of
     * reach from here.
     */
    @NotNull
    static String explain(@NotNull Throwable error) {
        return error instanceof TimeoutException
            ? error.getMessage() + " (the brokers must also be reachable at the addresses they advertise)"
            : CommonUtils.toString(error.getMessage(), error.getClass().getSimpleName());
    }

    @NotNull
    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getTopics(monitor);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return KafkaTopic.class;
    }

    @NotNull
    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) {
        topics = null;
        return this;
    }
}
