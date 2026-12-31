package br.com.catraca.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.UserRepository;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

class RegistrationServiceIntegrationTest extends IntegrationTestBase {

    @Autowired
    RegistrationService registrationService;
    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void cadastrosSimultaneosDoMesmoEmailCriamUmaContaERecusamOResto() throws Exception {
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<RegistrationResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                await(start);
                return registrationService.register(new RegistrationForm("Ana", "corrida@exemplo.com", "segredo"));
            }));
        }
        start.countDown();
        List<RegistrationResult> results = new ArrayList<>();
        for (CompletableFuture<RegistrationResult> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        assertThat(results).filteredOn(RegistrationResult::success).hasSize(1);
        assertThat(results).filteredOn(result -> !result.success()).hasSize(threads - 1)
                .allSatisfy(result -> assertThat(result.errors())
                        .containsExactly(java.util.Map.entry("email", "E-mail já cadastrado")));
        assertThat(jdbc.queryForObject("select count(*) from users where email = 'corrida@exemplo.com'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void violacaoDoIndiceUnicoDoEmailViraEmailJaCadastrado() {
        RegistrationService service = new RegistrationService(repositoryThatLosesTheRace(
                new DataIntegrityViolationException("could not execute statement",
                        new RuntimeException("ERROR: duplicate key value violates unique constraint \"users_email_key\""))),
                passwordEncoder);
        RegistrationResult result = service.register(new RegistrationForm("Ana", "ana@exemplo.com", "segredo"));
        assertThat(result.success()).isFalse();
        assertThat(result.errors()).containsExactly(java.util.Map.entry("email", "E-mail já cadastrado"));
    }

    @Test
    void outraViolacaoNaoEMascarada() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("x",
                new RuntimeException("ERROR: new row violates check constraint \"users_role_check\""));
        RegistrationService service = new RegistrationService(repositoryThatLosesTheRace(other), passwordEncoder);
        assertThatThrownBy(() -> service.register(new RegistrationForm("Ana", "ana@exemplo.com", "segredo")))
                .isSameAs(other);
    }

    private static UserRepository repositoryThatLosesTheRace(RuntimeException onSave) {
        return (UserRepository) Proxy.newProxyInstance(UserRepository.class.getClassLoader(),
                new Class<?>[] {UserRepository.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "existsByEmail" -> false;
                    case "save" -> throw onSave;
                    case "toString" -> "UserRepository(teste)";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
