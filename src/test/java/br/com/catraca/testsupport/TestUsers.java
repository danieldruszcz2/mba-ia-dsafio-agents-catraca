package br.com.catraca.testsupport;

import br.com.catraca.domain.Role;
import br.com.catraca.domain.User;
import br.com.catraca.domain.UserRepository;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.identity.SeedRunner;
import br.com.catraca.shared.Emails;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Contas para os testes: as da seed e contas novas, todas com a senha {@link #PASSWORD}. */
public class TestUsers {

    /** Senha de todas as contas criadas aqui; igual à da seed, para os fluxos de login. */
    public static final String PASSWORD = "catraca123";

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final SeedRunner seedRunner;

    public TestUsers(UserRepository users, PasswordEncoder passwordEncoder, SeedRunner seedRunner) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.seedRunner = seedRunner;
    }

    /** Conta da seed "Organizador A" (SeedRunner.seed(), idempotente). */
    public CurrentUser organizerA() {
        return seedAccount("organizador.a@catraca.test");
    }

    /** Conta da seed "Organizador B" (SeedRunner.seed(), idempotente). */
    public CurrentUser organizerB() {
        return seedAccount("organizador.b@catraca.test");
    }

    /** Conta da seed "Participante" (SeedRunner.seed(), idempotente). */
    public CurrentUser participant() {
        return seedAccount("participante@catraca.test");
    }

    /** Organizador novo com e-mail único (organizador.N@teste.catraca). */
    public CurrentUser newOrganizer() {
        int n = SEQ.incrementAndGet();
        return create("Organizador " + n, "organizador." + n + "@teste.catraca", PASSWORD, Role.ORGANIZER);
    }

    /** Participante novo com e-mail único (participante.N@teste.catraca). */
    public CurrentUser newParticipant() {
        int n = SEQ.incrementAndGet();
        return create("Participante " + n, "participante." + n + "@teste.catraca", PASSWORD, Role.PARTICIPANT);
    }

    /** Conta com dados explícitos; e-mail normalizado com Emails.normalize; senha com o PasswordEncoder. */
    public CurrentUser create(String name, String email, String rawPassword, Role role) {
        User user = users.save(User.create(name.trim(), Emails.normalize(email), passwordEncoder.encode(rawPassword),
                role));
        return CurrentUser.of(user);
    }

    /**
     * MockMvc autenticado com o CurrentUser como principal:
     * mvc.get().uri("/organizador").with(testUsers.as(user)).
     * Para POST, combine com SecurityMockMvcRequestPostProcessors.csrf().
     */
    public RequestPostProcessor as(CurrentUser user) {
        return SecurityMockMvcRequestPostProcessors.user(user);
    }

    private CurrentUser seedAccount(String email) {
        seedRunner.seed();
        return users.findByEmail(email)
                .map(CurrentUser::of)
                .orElseThrow(() -> new IllegalStateException("Conta da seed ausente: " + email));
    }
}
