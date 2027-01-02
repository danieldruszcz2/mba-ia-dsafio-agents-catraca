package br.com.catraca.identity;

import br.com.catraca.domain.Role;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seed idempotente das contas de demonstração, a cada subida (depois do Flyway, antes de a app
 * ficar pronta). Conta já existente não é alterada, nem a senha.
 */
@Component
public class SeedRunner implements ApplicationRunner {

    public static final String PASSWORD = "catraca123";
    public static final List<SeedAccount> ACCOUNTS = List.of(
            new SeedAccount("Organizador A", "organizador.a@catraca.test", Role.ORGANIZER),
            new SeedAccount("Organizador B", "organizador.b@catraca.test", Role.ORGANIZER),
            new SeedAccount("Participante", "participante@catraca.test", Role.PARTICIPANT));

    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);
    private static final String INSERT = """
            insert into users (name, email, password_hash, role)
            values (?, ?, ?, ?)
            on conflict (email) do nothing
            """;

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;

    public SeedRunner(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Idempotente. Para cada conta: INSERT ... ON CONFLICT (email) DO NOTHING, com o hash de
     * PASSWORD gerado pelo PasswordEncoder. Loga, em INFO:
     * "Seed concluída: 3 contas (criadas: N, já existentes: M)".
     */
    @Transactional
    public SeedResult seed() {
        int created = 0;
        for (SeedAccount account : ACCOUNTS) {
            created += jdbc.update(INSERT, account.name(), account.email(), passwordEncoder.encode(PASSWORD),
                    account.role().name());
        }
        SeedResult result = new SeedResult(created, ACCOUNTS.size() - created);
        log.info("Seed concluída: {} contas (criadas: {}, já existentes: {})", ACCOUNTS.size(), result.created(),
                result.existing());
        return result;
    }

    /** Na subida da aplicação: chama seed(). */
    @Override
    public void run(ApplicationArguments args) {
        seed();
    }
}
