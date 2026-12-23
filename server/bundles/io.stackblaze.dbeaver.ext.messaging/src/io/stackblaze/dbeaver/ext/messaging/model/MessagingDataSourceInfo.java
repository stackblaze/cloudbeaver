package io.stackblaze.dbeaver.ext.messaging.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.model.impl.AbstractDataSourceInfo;
import org.osgi.framework.Version;

public class MessagingDataSourceInfo extends AbstractDataSourceInfo {

    private final String productName;
    private final String productVersion;
    private final String driverName;
    private final String driverVersion;

    public MessagingDataSourceInfo(
        @NotNull String productName,
        @NotNull String productVersion,
        @NotNull String driverName,
        @NotNull String driverVersion
    ) {
        this.productName = productName;
        this.productVersion = productVersion;
        this.driverName = driverName;
        this.driverVersion = driverVersion;
    }

    @NotNull
    @Override
    public String getDatabaseProductName() {
        return productName;
    }

    @NotNull
    @Override
    public String getDatabaseProductVersion() {
        return productVersion;
    }

    @NotNull
    @Override
    public Version getDatabaseVersion() {
        // Nothing here depends on it, and a Kafka broker does not tell its version.
        return Version.emptyVersion;
    }

    @NotNull
    @Override
    public String getDriverName() {
        return driverName;
    }

    @NotNull
    @Override
    public String getDriverVersion() {
        return driverVersion;
    }

    @Override
    public String getSchemaTerm() {
        return "";
    }

    @Override
    public String getProcedureTerm() {
        return "";
    }

    @Override
    public String getCatalogTerm() {
        return "";
    }

    @Override
    public boolean supportsResultSetLimit() {
        return true;
    }

    @Override
    public boolean isReadOnlyData() {
        return true;
    }

    @Override
    public boolean isReadOnlyMetaData() {
        return true;
    }

    @Override
    public boolean isDynamicMetadata() {
        return true;
    }
}
