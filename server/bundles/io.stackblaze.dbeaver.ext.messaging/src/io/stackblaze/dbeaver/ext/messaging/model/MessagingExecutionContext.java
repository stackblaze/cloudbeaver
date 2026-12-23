package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.DBCInvalidatePhase;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.impl.AbstractExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;

public class MessagingExecutionContext extends AbstractExecutionContext<MessagingDataSource, MessagingDataSource> {

    private volatile boolean connected = true;

    public MessagingExecutionContext(@NotNull MessagingDataSource dataSource, @NotNull String purpose) {
        super(dataSource, purpose);
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    @NotNull
    @Override
    public DBCSession openSession(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionPurpose purpose,
        @NotNull String task
    ) {
        return new MessagingSession(monitor, this, purpose, task);
    }

    @Override
    public void checkContextAlive(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!connected) {
            throw new DBCException("Connection is closed");
        }
    }

    @Override
    public void invalidateContext(@NotNull DBRProgressMonitor monitor, @NotNull DBCInvalidatePhase phase) {
        // Both clients reconnect by themselves on the next request.
    }

    @Override
    public void close() {
        connected = false;
        closeContext();
    }
}
