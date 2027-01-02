package br.com.catraca.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Base de todo teste de integração: contexto completo da aplicação (Spring Security ativo),
 * PostgreSQL real do db-test, MockMvc. Os testes NÃO são @Transactional: cada requisição
 * e cada fixture comitam de verdade (necessário para concorrência e para o MockMvc).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestSupportConfiguration.class)
public abstract class IntegrationTestBase {

    @Autowired
    protected MockMvcTester mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected DatabaseCleaner databaseCleaner;
    @Autowired
    protected TestUsers testUsers;
    @Autowired
    protected DomainFixtures fixtures;
    @Autowired
    protected AdjustableClock clock;

    /** Antes de cada teste: databaseCleaner.clean() e clock.reset(). */
    @BeforeEach
    protected void resetSharedState() {
        databaseCleaner.clean();
        clock.reset();
    }

    /** Nova sessão de navegador (cookies e CSRF reais) sobre o mvc. */
    protected BrowserSession newBrowser() {
        return new BrowserSession(mvc);
    }
}
