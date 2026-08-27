package com.jobinsight.backend;

import com.jobinsight.backend.config.DotenvEnvironmentPostProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.StandardEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DotenvEnvironmentPostProcessorTest {
    @TempDir
    private Path tempDir;

    @Test
    void loadsEnvFromCurrentDirectory() throws Exception {
        Files.writeString(tempDir.resolve(".env"), """
                MYSQL_USER=job_user
                JWT_SECRET="local-secret-with-at-least-32-chars"
                """);

        String oldUserDir = System.getProperty("user.dir");
        try {
            System.setProperty("user.dir", tempDir.toString());
            StandardEnvironment environment = new StandardEnvironment();

            new DotenvEnvironmentPostProcessor().postProcessEnvironment(environment, null);

            assertThat(environment.getProperty("MYSQL_USER")).isEqualTo("job_user");
            assertThat(environment.getProperty("JWT_SECRET")).isEqualTo("local-secret-with-at-least-32-chars");
        } finally {
            System.setProperty("user.dir", oldUserDir);
        }
    }

    @Test
    void loadsEnvFromParentDirectoryWhenRunningInsideBackend() throws Exception {
        Path backendDir = Files.createDirectories(tempDir.resolve("backend"));
        Files.writeString(tempDir.resolve(".env"), "MYSQL_DATABASE=job_insight\n");

        String oldUserDir = System.getProperty("user.dir");
        try {
            System.setProperty("user.dir", backendDir.toString());
            StandardEnvironment environment = new StandardEnvironment();

            new DotenvEnvironmentPostProcessor().postProcessEnvironment(environment, null);

            assertThat(environment.getProperty("MYSQL_DATABASE")).isEqualTo("job_insight");
        } finally {
            System.setProperty("user.dir", oldUserDir);
        }
    }
}
