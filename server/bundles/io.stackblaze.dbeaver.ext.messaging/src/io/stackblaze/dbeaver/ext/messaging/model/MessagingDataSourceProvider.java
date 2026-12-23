package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.model.connection.DBPConnectionConfiguration;
import org.jkiss.dbeaver.model.connection.DBPDriver;
import org.jkiss.dbeaver.model.impl.AbstractDataSourceProvider;
import org.jkiss.utils.CommonUtils;

/** What the Kafka and RabbitMQ providers share: no JDBC driver class, and a URL that is for display only. */
public abstract class MessagingDataSourceProvider<T extends MessagingDataSource>
    extends AbstractDataSourceProvider<T> {

    private final String scheme;

    protected MessagingDataSourceProvider(@NotNull Class<T> dataSourceClass, @NotNull String scheme) {
        super(dataSourceClass);
        this.scheme = scheme;
    }

    @Override
    public long getFeatures() {
        return FEATURE_NONE;
    }

    @Override
    public boolean providesDriverClasses(@NotNull DBPDriver driver) {
        return false;
    }

    @NotNull
    @Override
    public String getConnectionURL(@NotNull DBPDriver driver, @NotNull DBPConnectionConfiguration connectionInfo) {
        String url = scheme + "://" + CommonUtils.notEmpty(connectionInfo.getHostName())
            + ":" + CommonUtils.notEmpty(connectionInfo.getHostPort());
        String database = CommonUtils.notEmpty(connectionInfo.getDatabaseName());
        return database.isEmpty() ? url : url + "/" + database;
    }
}
