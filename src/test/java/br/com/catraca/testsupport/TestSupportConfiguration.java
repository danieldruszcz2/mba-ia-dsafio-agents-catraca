package br.com.catraca.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Beans de teste: AdjustableClock (@Primary, vence o Clock da aplicação), DatabaseCleaner,
 * TestUsers, DomainFixtures. Entra só pelo @Import da IntegrationTestBase.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestSupportConfiguration {

    @Bean
    @Primary
    AdjustableClock adjustableClock() {
        return new AdjustableClock();
    }

    @Bean
    DatabaseCleaner databaseCleaner(JdbcTemplate jdbc) {
        return new DatabaseCleaner(jdbc);
    }
}
