package com.jobinsight.backend;

import com.jobinsight.backend.config.AppProperties;
import com.jobinsight.backend.config.StartupConfigValidator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupConfigValidatorTest {
    @Test
    void rejectsMissingJwtSecret() {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret("");

        assertThatThrownBy(() -> new StartupConfigValidator(properties, validDataSource()).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void rejectsMockModeWithoutExplicitPasswords() {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret("test-jwt-secret-for-job-insight-backend-123456");
        properties.getMock().setEnabled(true);
        properties.getMock().setAdminPassword("");
        properties.getMock().setAnalystPassword("");

        assertThatThrownBy(() -> new StartupConfigValidator(properties, validDataSource()).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_ADMIN_PASSWORD");
    }

    @Test
    void secureDefaultsDoNotEnableMockCredentials() {
        AppProperties properties = new AppProperties();

        assertThat(properties.getMock().isEnabled()).isFalse();
        assertThat(properties.getMock().isOnDatabaseError()).isFalse();
        assertThat(properties.getMock().getAdminPassword()).isEmpty();
        assertThat(properties.getMock().getAnalystPassword()).isEmpty();
        assertThat(properties.getJwt().getExpirationMinutes()).isEqualTo(720);
        assertThat(properties.getLlm().getTimeoutMs()).isEqualTo(60000);
    }

    @Test
    void rejectsInvalidJwtExpiration() {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret("test-jwt-secret-for-job-insight-backend-123456");
        properties.getJwt().setExpirationMinutes(0);

        assertThatThrownBy(() -> new StartupConfigValidator(properties, validDataSource()).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_EXPIRES_MINUTES");
    }

    @Test
    void rejectsPlaceholderDatabaseUserInRealMode() {
        AppProperties properties = new AppProperties();
        properties.getJwt().setSecret("test-jwt-secret-for-job-insight-backend-123456");

        DataSourceProperties dataSource = validDataSource();
        dataSource.setUsername("TODO_READONLY_OR_APP_USER");

        assertThatThrownBy(() -> new StartupConfigValidator(properties, dataSource).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MYSQL_USER");
    }

    private DataSourceProperties validDataSource() {
        DataSourceProperties dataSource = new DataSourceProperties();
        dataSource.setUrl("jdbc:mariadb://localhost:3306/job_insight");
        dataSource.setUsername("job_insight_user");
        dataSource.setPassword("local-password");
        return dataSource;
    }
}
