package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataKind;
import org.jkiss.dbeaver.model.data.DBDDataFilter;
import org.jkiss.dbeaver.model.data.DBDDataReceiver;
import org.jkiss.dbeaver.model.exec.DBCExecutionSource;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.exec.DBCStatistics;
import org.jkiss.dbeaver.model.impl.SimpleTypedObject;
import org.jkiss.dbeaver.model.impl.local.LocalResultSet;
import org.jkiss.dbeaver.model.impl.local.LocalStatement;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;

import java.util.List;

/** A topic or queue whose messages the Data tab shows, as a read-only grid without filters or sorting. */
public interface MessageContainer extends DBSDataContainer {

    /** Messages shown when the grid does not ask for a number. */
    int DEFAULT_MESSAGES = 200;

    /** One column of the grid. */
    final class Column extends SimpleTypedObject {
        private final String name;
        private final DBPDataKind dataKind;

        private Column(@NotNull String name, @NotNull String typeName, @NotNull DBPDataKind dataKind) {
            super(typeName);
            this.name = name;
            this.dataKind = dataKind;
        }

        @NotNull
        public static Column text(@NotNull String name) {
            return new Column(name, "text", DBPDataKind.STRING);
        }

        @NotNull
        public static Column number(@NotNull String name) {
            return new Column(name, "number", DBPDataKind.NUMERIC);
        }

        @NotNull
        public static Column flag(@NotNull String name) {
            return new Column(name, "boolean", DBPDataKind.BOOLEAN);
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return dataKind;
        }
    }

    @NotNull
    List<Column> getMessageColumns();

    /** Rows with one value for each column. */
    @NotNull
    List<Object[]> readMessages(@NotNull DBRProgressMonitor monitor, long firstRow, long maxRows) throws DBException;

    @NotNull
    @Override
    default String[] getSupportedFeatures() {
        return new String[]{
            FEATURE_DATA_SELECT,
            FEATURE_DATA_COUNT,
        };
    }

    @NotNull
    @Override
    default DBCStatistics readData(
        @Nullable DBCExecutionSource source,
        @NotNull DBCSession session,
        @NotNull DBDDataReceiver dataReceiver,
        @Nullable DBDDataFilter dataFilter,
        long firstRow,
        long maxRows,
        long flags,
        int fetchSize
    ) throws DBException {
        DBCStatistics statistics = new DBCStatistics();
        long start = System.currentTimeMillis();
        List<Object[]> rows = readMessages(
            session.getProgressMonitor(), Math.max(0, firstRow), maxRows > 0 ? maxRows : DEFAULT_MESSAGES);
        statistics.setExecuteTime(System.currentTimeMillis() - start);

        try (
            LocalStatement statement = new LocalStatement(session, "Messages of " + getName());
            LocalResultSet<LocalStatement> resultSet = new LocalResultSet<>(session, statement);
            dataReceiver
        ) {
            for (Column column : getMessageColumns()) {
                resultSet.addColumn(column.name, column);
            }
            rows.forEach(resultSet::addRow);
            dataReceiver.fetchStart(session, resultSet, firstRow, maxRows);
            while (resultSet.nextRow()) {
                dataReceiver.fetchRow(session, resultSet);
            }
            dataReceiver.fetchEnd(session, resultSet);
        }
        statistics.setRowsFetched(rows.size());
        return statistics;
    }
}
