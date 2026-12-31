package br.com.catraca.identity;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Role;
import br.com.catraca.testsupport.IntegrationTestBase;
import br.com.catraca.testsupport.TestUsers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(OutputCaptureExtension.class)
class SeedRunnerIntegrationTest extends IntegrationTestBase {

    @Autowired
    SeedRunner seedRunner;
    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void bancoVazioCriaAsTresContas(CapturedOutput output) {
        assertThat(count()).isZero();

        SeedResult result = seedRunner.seed();

        assertThat(result).isEqualTo(new SeedResult(3, 0));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select name, email, role, password_hash from users order by id");
        assertThat(rows).extracting(row -> row.get("name"), row -> row.get("email"), row -> row.get("role"))
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Organizador A", "organizador.a@catraca.test", "ORGANIZER"),
                        org.assertj.core.groups.Tuple.tuple("Organizador B", "organizador.b@catraca.test", "ORGANIZER"),
                        org.assertj.core.groups.Tuple.tuple("Participante", "participante@catraca.test", "PARTICIPANT"));
        assertThat(rows).allSatisfy(row ->
                assertThat(passwordEncoder.matches("catraca123", (String) row.get("password_hash"))).isTrue());
        assertThat(output).contains("Seed concluída: 3 contas (criadas: 3, já existentes: 0)");
    }

    @Test
    void segundaExecucaoNaoCriaNadaENaoFalha(CapturedOutput output) {
        seedRunner.seed();
        List<Map<String, Object>> before = jdbc.queryForList("select * from users order by id");

        SeedResult again = seedRunner.seed();

        assertThat(again).isEqualTo(new SeedResult(0, 3));
        assertThat(jdbc.queryForList("select * from users order by id")).isEqualTo(before);
        assertThat(output).contains("Seed concluída: 3 contas (criadas: 0, já existentes: 3)");
    }

    @Test
    void contaExistenteNaoEAlterada() {
        testUsers.create("Outro Nome", "organizador.a@catraca.test", "outra-senha", Role.PARTICIPANT);
        String hash = jdbc.queryForObject("select password_hash from users where email = 'organizador.a@catraca.test'",
                String.class);

        SeedResult result = seedRunner.seed();

        assertThat(result).isEqualTo(new SeedResult(2, 1));
        Map<String, Object> row = jdbc.queryForMap(
                "select name, role, password_hash from users where email = 'organizador.a@catraca.test'");
        assertThat(row.get("name")).isEqualTo("Outro Nome");
        assertThat(row.get("role")).isEqualTo("PARTICIPANT");
        assertThat(row.get("password_hash")).isEqualTo(hash);
        assertThat(passwordEncoder.matches("outra-senha", hash)).isTrue();
        assertThat(count()).isEqualTo(3);
    }

    @Test
    void contasESenhaDaSeedSaoAsMesmasDoTestUsers() {
        assertThat(SeedRunner.PASSWORD).isEqualTo(TestUsers.PASSWORD).isEqualTo("catraca123");
        assertThat(SeedRunner.ACCOUNTS).containsExactly(
                new SeedAccount("Organizador A", "organizador.a@catraca.test", Role.ORGANIZER),
                new SeedAccount("Organizador B", "organizador.b@catraca.test", Role.ORGANIZER),
                new SeedAccount("Participante", "participante@catraca.test", Role.PARTICIPANT));
    }

    @Test
    void contasDaSeedEntram() {
        seedRunner.seed();
        var a = newBrowser().login("organizador.a@catraca.test", "catraca123");
        var b = newBrowser().login("organizador.b@catraca.test", "catraca123");
        var p = newBrowser().login("participante@catraca.test", "catraca123");
        assertThat(a.getResponse().getHeader("Location")).isEqualTo("/organizador");
        assertThat(b.getResponse().getHeader("Location")).isEqualTo("/organizador");
        assertThat(p.getResponse().getHeader("Location")).isEqualTo("/");
    }

    private int count() {
        return jdbc.queryForObject("select count(*) from users", Integer.class);
    }
}
