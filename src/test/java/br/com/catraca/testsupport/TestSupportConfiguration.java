package br.com.catraca.testsupport;

import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.PaymentJobRepository;
import br.com.catraca.domain.TicketRepository;
import br.com.catraca.domain.UserRepository;
import br.com.catraca.identity.SeedRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;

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

    @Bean
    TestUsers testUsers(UserRepository users, PasswordEncoder passwordEncoder, SeedRunner seedRunner) {
        return new TestUsers(users, passwordEncoder, seedRunner);
    }

    @Bean
    DomainFixtures domainFixtures(EventRepository events, TicketRepository tickets, PaymentJobRepository paymentJobs,
                                  UserRepository users, PlatformTransactionManager transactionManager,
                                  AdjustableClock clock) {
        return new DomainFixtures(events, tickets, paymentJobs, users, transactionManager, clock);
    }
}
