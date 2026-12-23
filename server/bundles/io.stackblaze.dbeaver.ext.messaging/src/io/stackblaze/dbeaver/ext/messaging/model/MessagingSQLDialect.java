package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.model.impl.sql.BasicSQLDialect;

/** CloudBeaver needs a dialect to attach a connection. Brokers have no query language, so this one is empty. */
public class MessagingSQLDialect extends BasicSQLDialect {

    static final MessagingSQLDialect INSTANCE = new MessagingSQLDialect();

    /** Public: the sqlDialect extension point creates it. */
    public MessagingSQLDialect() {
    }

    @NotNull
    @Override
    public String getDialectId() {
        return "messaging";
    }

    @NotNull
    @Override
    public String getDialectName() {
        return "Messaging";
    }

    /** Nothing is ever quoted for a query, and the grid would show the quotes around column names. */
    @Override
    public String[][] getIdentifierQuoteStrings() {
        return new String[0][];
    }

    @Override
    public boolean supportsAliasInSelect() {
        return false;
    }

    @Override
    public boolean supportsOrderBy() {
        return false;
    }

    @Override
    public boolean isDelimiterAfterQuery() {
        return false;
    }

    @Override
    public String[] getExecuteKeywords() {
        return new String[0];
    }
}
