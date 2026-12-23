package io.stackblaze.dbeaver.ext.messaging.kafka;

import io.stackblaze.dbeaver.ext.messaging.model.MessagingDataSourceProvider;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public class KafkaDataSourceProvider extends MessagingDataSourceProvider<KafkaDataSource> {

    public KafkaDataSourceProvider() {
        super(KafkaDataSource.class, "kafka");
    }

    @NotNull
    @Override
    public KafkaDataSource openDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container
    ) throws DBException {
        return new KafkaDataSource(monitor, container);
    }
}
