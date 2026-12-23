package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonElement;
import io.stackblaze.dbeaver.ext.messaging.model.MessageContainer;
import io.stackblaze.dbeaver.ext.messaging.model.PayloadText;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.data.DBDDataFilter;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.DBCExecutionSource;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

import java.util.ArrayList;
import java.util.List;

/**
 * A classic queue, or a quorum queue without a delivery limit. The Data tab peeks at its head: a queue can only be read
 * from the front, so these are the oldest messages, the next ones a consumer
 * gets, and not the newest.
 */
public class RabbitPeekableQueue extends RabbitQueue implements MessageContainer {

    RabbitPeekableQueue(
        @NotNull RabbitVirtualHost virtualHost,
        @NotNull String name,
        @NotNull RabbitQueueFigures figures
    ) {
        super(virtualHost, name, figures);
    }

    @NotNull
    @Override
    protected String describePeek() {
        if (getFigures().isQuorum()) {
            return "The Data tab shows the messages while at most " + RabbitQueueFigures.MAX_QUORUM_PEEK
                + " are ready. RabbitMQ hands them out and puts them back at the end of the queue: none is lost, "
                + "because this queue has no delivery limit, but messages that arrive during the look get ahead of "
                + "them. Each look also raises their delivery count, so if the queue gets a limit later, messages "
                + "already over it are dropped or dead-lettered the next time they are put back.";
        }
        return "The Data tab peeks at up to " + RabbitQueueFigures.MAX_PEEK + " messages from the head of the queue. "
            + "RabbitMQ hands them out and puts them back: they stay in the queue, but come back marked as "
            + "redelivered, and consumers do not get them while the peek runs.";
    }

    @NotNull
    @Override
    public List<Column> getMessageColumns() {
        return RabbitMessage.COLUMNS;
    }

    @NotNull
    @Override
    public List<Object[]> readMessages(
        @NotNull DBRProgressMonitor monitor,
        long firstRow,
        long maxRows
    ) throws DBException {
        // Every page starts at the head again, so a page past the limit must not touch the queue at all.
        if (firstRow >= getFigures().maxPeek()) {
            return List.of();
        }
        monitor.subTask("Peek at messages of " + getName());
        // Asked again right before the peek: a queue of the same name may have
        // been declared anew as a quorum queue since the tree was loaded, or a
        // policy may have given it a delivery limit.
        RabbitQueueFigures figures = reload().getFigures();
        String refusal = figures.peekRefusal() != null ? figures.peekRefusal() : figures.peekRefusalNow();
        if (refusal != null) {
            throw new DBCException(refusal);
        }
        int count = figures.peekCount(firstRow + Math.min(maxRows, RabbitQueueFigures.MAX_PEEK));
        List<Object[]> rows = new ArrayList<>();
        int position = 0;
        for (JsonElement message : getDataSource().getApi().peek(
            getVirtualHostName(), getName(), count, PayloadText.MAX_TEXT_BYTES)) {
            position++;
            if (position > firstRow && rows.size() < maxRows) {
                rows.add(RabbitMessage.toRow(position, message.getAsJsonObject()));
            }
        }
        return rows;
    }

    @Override
    public long countData(
        @NotNull DBCExecutionSource source,
        @NotNull DBCSession session,
        @Nullable DBDDataFilter dataFilter,
        long flags
    ) throws DBException {
        Long ready = reload().getMessagesReady();
        return ready == null ? -1 : ready;
    }

    @NotNull
    private RabbitQueue reload() throws DBException {
        RabbitQueue fresh = getParentObject().reloadQueue(getName());
        if (fresh == null) {
            throw new DBCException("Queue '" + getName() + "' does not exist any more");
        }
        return fresh;
    }
}
