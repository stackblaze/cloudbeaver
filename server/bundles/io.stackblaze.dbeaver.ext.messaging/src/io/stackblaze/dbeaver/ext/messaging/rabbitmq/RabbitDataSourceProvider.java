package io.stackblaze.dbeaver.ext.messaging.rabbitmq;

import io.stackblaze.dbeaver.ext.messaging.model.MessagingDataSourceProvider;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public class RabbitDataSourceProvider extends MessagingDataSourceProvider<RabbitDataSource> {

    public RabbitDataSourceProvider() {
        super(RabbitDataSource.class, "rabbitmq");
    }

    @NotNull
    @Override
    public RabbitDataSource openDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container
    ) throws DBException {
        return new RabbitDataSource(monitor, container);
    }
}
