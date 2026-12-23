package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPRefreshableObject;
import org.jkiss.dbeaver.model.meta.Property;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;

/**
 * A RabbitMQ queue without a Data tab: a stream or a quorum queue with a
 * delivery limit, whose messages cannot be looked at safely. {@link RabbitPeekableQueue} has one.
 */
public class RabbitQueue implements DBPRefreshableObject {

    private final RabbitVirtualHost virtualHost;
    private final String name;
    private final RabbitQueueFigures figures;

    RabbitQueue(@NotNull RabbitVirtualHost virtualHost, @NotNull String name, @NotNull RabbitQueueFigures figures) {
        this.virtualHost = virtualHost;
        this.name = name;
        this.figures = figures;
    }

    @NotNull
    static RabbitQueue of(@NotNull RabbitVirtualHost virtualHost, @NotNull JsonObject queue) {
        String name = queue.get("name").getAsString();
        RabbitQueueFigures figures = RabbitQueueFigures.of(queue);
        return figures.peekRefusal() == null
            ? new RabbitPeekableQueue(virtualHost, name, figures)
            : new RabbitQueue(virtualHost, name, figures);
    }

    @NotNull
    RabbitQueueFigures getFigures() {
        return figures;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @NotNull
    @Property(viewable = true, order = 2)
    public String getType() {
        return figures.type();
    }

    @Nullable
    @Property(viewable = true, order = 3)
    public Long getMessagesReady() {
        return figures.messagesReady();
    }

    @Nullable
    @Property(viewable = true, order = 4)
    public Long getMessagesUnacked() {
        return figures.messagesUnacked();
    }

    @Nullable
    @Property(viewable = true, order = 5)
    public Long getConsumers() {
        return figures.consumers();
    }

    @NotNull
    @Property(viewable = true, order = 6)
    public String getVirtualHostName() {
        return virtualHost.getName();
    }

    @Nullable
    @Property(viewable = true, order = 7)
    public String getState() {
        return figures.state();
    }

    /** The property itself: an override would lose the annotation, and the Info panel would not show it. */
    @Nullable
    @Override
    @Property(order = 8)
    public final String getDescription() {
        return describePeek();
    }

    /** What looking at the messages does, or why there is no Data tab. */
    @Nullable
    protected String describePeek() {
        return figures.peekRefusal();
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @NotNull
    @Override
    public RabbitVirtualHost getParentObject() {
        return virtualHost;
    }

    @NotNull
    @Override
    public RabbitDataSource getDataSource() {
        return virtualHost.getDataSource();
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return virtualHost.reloadQueue(name);
    }
}
