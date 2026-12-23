package io.stackblaze.dbeaver.ext.messaging.kafka;

import io.stackblaze.dbeaver.ext.messaging.model.MessageContainer;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.KafkaException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPRefreshableObject;
import org.jkiss.dbeaver.model.data.DBDDataFilter;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.DBCExecutionSource;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.meta.Property;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;

import java.time.Duration;
import java.util.List;

/** A Kafka topic. The Data tab shows its newest messages, newest first. */
public class KafkaTopic implements MessageContainer, DBPRefreshableObject {

    /** How far back the grid can page. Every page is read again from the end of the topic. */
    static final int MAX_MESSAGES = 1000;

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(1);

    private static final List<Column> COLUMNS = List.of(
        Column.number("partition"),
        Column.number("offset"),
        Column.text("timestamp"),
        Column.text("key"),
        Column.text("value"),
        Column.text("headers"),
        Column.number("value_bytes")
    );

    private final KafkaDataSource dataSource;
    private final String name;
    private final KafkaTopicFigures figures;

    KafkaTopic(@NotNull KafkaDataSource dataSource, @NotNull String name, @NotNull KafkaTopicFigures figures) {
        this.dataSource = dataSource;
        this.name = name;
        this.figures = figures;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @Property(viewable = true, order = 2)
    public int getPartitions() {
        return figures.partitions();
    }

    @Property(viewable = true, order = 3)
    public int getCopies() {
        return figures.copies();
    }

    @Nullable
    @Property(viewable = true, order = 4)
    public Long getMessages() {
        return figures.messages();
    }

    @Property(viewable = true, order = 5)
    public int getMissingCopies() {
        return figures.missingCopies();
    }

    @Property(viewable = true, order = 6)
    public int getOffline() {
        return figures.offline();
    }

    @NotNull
    @Override
    @Property(order = 7)
    public String getDescription() {
        return "Kafka topic. The Data tab shows the newest messages (at most " + MAX_MESSAGES
            + "), without joining a consumer group or committing offsets.";
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @NotNull
    @Override
    public DBSObject getParentObject() {
        return dataSource;
    }

    @NotNull
    @Override
    public KafkaDataSource getDataSource() {
        return dataSource;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return dataSource.reloadTopic(name);
    }

    @NotNull
    @Override
    public List<Column> getMessageColumns() {
        return COLUMNS;
    }

    @NotNull
    @Override
    public List<Object[]> readMessages(
        @NotNull DBRProgressMonitor monitor,
        long firstRow,
        long maxRows
    ) throws DBException {
        if (firstRow >= MAX_MESSAGES) {
            return List.of();
        }
        int count = (int) Math.min(firstRow + Math.min(maxRows, MAX_MESSAGES), MAX_MESSAGES);
        monitor.subTask("Read messages of " + name);
        try {
            Consumer<byte[], byte[]> consumer = KafkaClients.consumer(dataSource.getBootstrap());
            try {
                return new KafkaNewestMessages(consumer, name, READ_TIMEOUT, monitor::isCanceled)
                    .read(count).stream()
                    .skip(firstRow)
                    .map(KafkaMessage::toRow)
                    .toList();
            } finally {
                consumer.close(CloseOptions.timeout(CLOSE_TIMEOUT));
            }
        } catch (KafkaException e) {
            throw new DBCException("Failed to read topic '" + name + "': " + KafkaDataSource.explain(e), e);
        }
    }

    @Override
    public long countData(
        @NotNull DBCExecutionSource source,
        @NotNull DBCSession session,
        @Nullable DBDDataFilter dataFilter,
        long flags
    ) throws DBException {
        KafkaTopic fresh = dataSource.reloadTopic(name);
        return fresh == null || fresh.getMessages() == null ? -1 : fresh.getMessages();
    }
}
