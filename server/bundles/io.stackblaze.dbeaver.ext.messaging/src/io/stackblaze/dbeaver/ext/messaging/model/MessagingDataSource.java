package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPRefreshableObject;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.impl.AbstractSimpleDataSource;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.sql.SQLDialect;
import org.jkiss.dbeaver.model.struct.DBSObject;

/** Root of a message broker connection: one instance, no SQL. */
public abstract class MessagingDataSource extends AbstractSimpleDataSource<MessagingExecutionContext>
    implements DBPRefreshableObject {

    protected MessagingDataSource(@NotNull DBPDataSourceContainer container) {
        super(container);
        executionContext = new MessagingExecutionContext(this, "Main");
        addExecutionContext(executionContext);
    }

    /** What to do instead of running a query, for the error a SQL editor on this connection shows. */
    @NotNull
    protected abstract String getBrowsingHint();

    /** Frees the client. Called once, when the connection closes. */
    protected abstract void closeClient();

    @NotNull
    @Override
    public SQLDialect getSQLDialect() {
        return MessagingSQLDialect.INSTANCE;
    }

    /** Lists the first level, so an unreachable broker fails the connect and not the first click in the tree. */
    @Override
    public void initialize(@NotNull DBRProgressMonitor monitor) throws DBException {
        getChildren(monitor);
    }

    @NotNull
    @Override
    public MessagingExecutionContext openIsolatedContext(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String purpose,
        @Nullable DBCExecutionContext initFrom
    ) {
        return new MessagingExecutionContext(this, purpose);
    }

    @Override
    public void shutdown(@NotNull DBRProgressMonitor monitor) {
        super.shutdown(monitor);
        closeClient();
    }

    @Nullable
    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        for (DBSObject child : getChildren(monitor)) {
            if (child.getName().equals(childName)) {
                return child;
            }
        }
        return null;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException {
        getChildren(monitor);
    }
}
