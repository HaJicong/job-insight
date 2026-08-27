package com.jobinsight.backend.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.stereotype.Component;

@Component
public class StartupConfigValidator implements ApplicationRunner {
    private static final int MIN_JWT_SECRET_LENGTH = 32;

    private final AppProperties properties;
    private final DataSourceProperties dataSourceProperties;

    public StartupConfigValidator(AppProperties properties, DataSourceProperties dataSourceProperties) {
        this.properties = properties;
        this.dataSourceProperties = dataSourceProperties;
    }

    @Override
    public void run(ApplicationArguments args) {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.isBlank() || secret.length() < MIN_JWT_SECRET_LENGTH) {
            throw new IllegalStateException("JWT_SECRET must be configured and at least 32 characters long.");
        }
        if (properties.getJwt().getExpirationMinutes() <= 0) {
            throw new IllegalStateException("JWT_EXPIRES_MINUTES must be greater than 0.");
        }
        if (properties.getMock().isEnabled()) {
            requireMockPassword(properties.getMock().getAdminPassword(), "MOCK_ADMIN_PASSWORD");
            requireMockPassword(properties.getMock().getAnalystPassword(), "MOCK_ANALYST_PASSWORD");
        } else {
            requireDatabaseConfig(dataSourceProperties.getUrl(), "MYSQL_HOST/MYSQL_PORT/MYSQL_DATABASE");
            requireDatabaseConfig(dataSourceProperties.getUsername(), "MYSQL_USER");
            requireDatabaseConfig(dataSourceProperties.getPassword(), "MYSQL_PASSWORD");
        }
    }

    private void requireMockPassword(String value, String name) {
        if (value == null || value.isBlank() || value.length() < 8) {
            throw new IllegalStateException(name + " must be configured and at least 8 characters long when mock mode is enabled.");
        }
    }

    private void requireDatabaseConfig(String value, String name) {
        if (value == null || value.isBlank() || looksLikePlaceholder(value)) {
            throw new IllegalStateException(name + " must be configured with a non-placeholder value when APP_MOCK_ENABLED=false.");
        }
    }

    private boolean looksLikePlaceholder(String value) {
        String normalized = value.trim().toLowerCase();
        return normalized.contains("todo")
                || normalized.contains("your_")
                || normalized.contains("your-")
                || normalized.contains("<")
                || normalized.contains(">");
    }
}
