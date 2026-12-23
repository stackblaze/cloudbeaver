package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import com.google.gson.JsonObject;
import io.stackblaze.dbeaver.ext.messaging.model.MessagingDataSource;
import io.stackblaze.dbeaver.ext.messaging.model.MessagingDataSourceInfo;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPDataSourceInfo;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.List;

/** A RabbitMQ cluster, read over its management HTTP API. Children are its virtual hosts. */
public class RabbitDataSource extends MessagingDataSource {

    private static final int DEFAULT_PORT = 15672;

    private final RabbitManagementApi api;
    private final DBPDataSourceInfo info;
    private List<RabbitVirtualHost> virtualHosts;

    public RabbitDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container
    ) throws DBException {
        super(container);
        DBPConnectionConfiguration cfg = container.getActualConnectionConfiguration();
        String host = CommonUtils.notEmpty(cfg.getHostName());
        int port = CommonUtils.toInt(cfg.getHostPort(), DEFAULT_PORT);

        monitor.subTask("Connect to RabbitMQ " + host + ":" + port);
        api = new RabbitManagementApi(
            host, port, CommonUtils.notEmpty(cfg.getUserName()), CommonUtils.notEmpty(cfg.getUserPassword()));
        try {
            JsonObject overview = api.overview();
            info = new MessagingDataSourceInfo(
                "RabbitMQ",
                overview.get("rabbitmq_version").getAsString(),
                "RabbitMQ management HTTP API (Stackblaze)",
                "1.0");
        } catch (DBException e) {
            closeClient();
            throw new DBException("Failed to connect to RabbitMQ at " + host + ":" + port + ": " + e.getMessage(), e);
        }
    }

    @NotNull
    RabbitManagementApi getApi() {
        return api;
    }

    @NotNull
    @Override
    public DBPDataSourceInfo getInfo() {
        return info;
    }

    @NotNull
    @Override
    protected String getBrowsingHint() {
        return "RabbitMQ has no query language. Open a queue in the navigator: its Data tab shows messages.";
    }

    @Override
    protected void closeClient() {
        api.close();
    }

    /** All virtual hosts, or only the one the connection names as its database. */
    @NotNull
    public synchronized List<RabbitVirtualHost> getVirtualHosts(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        if (virtualHosts == null) {
            monitor.subTask("List RabbitMQ virtual hosts");
            String only = CommonUtils.notEmpty(
                container.getActualConnectionConfiguration().getDatabaseName());
            List<String> names = only.isEmpty() ? api.virtualHosts() : List.of(only);
            virtualHosts = names.stream().sorted().map(name -> new RabbitVirtualHost(this, name)).toList();
        }
        return virtualHosts;
    }

    @NotNull
    @Override
    public Collection<? extends DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getVirtualHosts(monitor);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return RabbitVirtualHost.class;
    }

    @NotNull
    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) {
        virtualHosts = null;
        return this;
    }
}
