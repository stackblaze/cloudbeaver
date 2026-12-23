package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPRefreshableObject;
import org.jkiss.dbeaver.model.meta.Property;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** A RabbitMQ virtual host. Children are its queues. */
public class RabbitVirtualHost implements DBSObjectContainer, DBPRefreshableObject {

    private static final int MAX_QUEUES = 1000;

    private final RabbitDataSource dataSource;
    private final String name;
    private List<RabbitQueue> queues;

    RabbitVirtualHost(@NotNull RabbitDataSource dataSource, @NotNull String name) {
        this.dataSource = dataSource;
        this.name = name;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @NotNull
    @Override
    @Property(order = 2)
    public String getDescription() {
        return "RabbitMQ virtual host. Lists at most " + MAX_QUEUES + " queues.";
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
    public RabbitDataSource getDataSource() {
        return dataSource;
    }

    @NotNull
    public synchronized List<RabbitQueue> getQueues(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (queues == null) {
            monitor.subTask("List queues of " + name);
            List<RabbitQueue> found = new ArrayList<>();
            for (JsonObject queue : dataSource.getApi().queues(name, MAX_QUEUES)) {
                found.add(RabbitQueue.of(this, queue));
            }
            queues = found;
        }
        return queues;
    }

    /** The queue as it is now, or null when it was deleted. */
    @Nullable
    synchronized RabbitQueue reloadQueue(@NotNull String queueName) throws DBException {
        JsonObject found = dataSource.getApi().queue(name, queueName);
        RabbitQueue fresh = found == null ? null : RabbitQueue.of(this, found);
        if (queues != null) {
            List<RabbitQueue> updated = new ArrayList<>(queues);
            if (fresh == null) {
                updated.removeIf(queue -> queue.getName().equals(queueName));
            } else {
                updated.replaceAll(queue -> queue.getName().equals(queueName) ? fresh : queue);
            }
            queues = updated;
        }
        return fresh;
    }

    @NotNull
    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getQueues(monitor);
    }

    @Nullable
    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        for (RabbitQueue queue : getQueues(monitor)) {
            if (queue.getName().equals(childName)) {
                return queue;
            }
        }
        return null;
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return RabbitQueue.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException {
        getQueues(monitor);
    }

    @NotNull
    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) {
        queues = null;
        return this;
    }
}
