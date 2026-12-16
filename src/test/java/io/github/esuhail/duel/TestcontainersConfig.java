package io.github.esuhail.duel;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * A real Postgres in Docker for integration tests, instead of H2: the schema
 * uses Postgres features (partial index, FOR UPDATE semantics, TIMESTAMPTZ),
 * and a test that passes on a different database proves little.
 * {@code @ServiceConnection} points Spring's datasource at the container.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {
    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>("postgres:17-alpine");
    }
}
