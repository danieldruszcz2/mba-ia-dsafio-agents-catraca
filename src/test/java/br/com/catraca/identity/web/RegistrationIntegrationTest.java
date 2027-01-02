package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class RegistrationIntegrationTest extends IntegrationTestBase {

    private static final String PASSWORD_LENGTH = "A senha deve ter entre 6 e 72 caracteres";

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void formularioVazioParaVisitante() {
        assertThat(newBrowser().get("/cadastro")).hasStatusOk().bodyText()
                .contains("<title>Cadastro · Catraca</title>")
                .contains("<h1>Criar conta</h1>")
                .contains("<form id=\"form-cadastro\" method=\"post\" action=\"/cadastro\">")
                .contains("name=\"_csrf\"")
                .contains("<input type=\"text\" name=\"name\" value=\"\">")
                .contains("<input type=\"email\" name=\"email\" value=\"\">")
                .contains("<input type=\"password\" name=\"password\">")
                .contains("<button type=\"submit\">Criar conta</button>")
                .contains("<a href=\"/entrar\">Já tenho conta</a>")
                .doesNotContain("class=\"erro\"")
                .doesNotContain("maxlength")
                .doesNotContain("pattern=");
    }

    @Test
    void sucessoCriaParticipanteSemLoginAutomatico() {
        BrowserSession browser = newBrowser();
        MvcTestResult result = browser.post("/cadastro", "name=  Ana Souza  ", "email=  Ana.Souza@Exemplo.COM ",
                "password=minha senha");
        assertThat(result).hasStatus(302);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/entrar?cadastrado");

        Map<String, Object> row = jdbc.queryForMap(
                "select name, role, password_hash from users where email = 'ana.souza@exemplo.com'");
        assertThat(row.get("name")).isEqualTo("Ana Souza");
        assertThat(row.get("role")).isEqualTo("PARTICIPANT");
        String hash = (String) row.get("password_hash");
        assertThat(hash).startsWith("$2a$10$");
        assertThat(passwordEncoder.matches("minha senha", hash)).isTrue();

        // sem login automático: a sessão continua de visitante
        assertThat(browser.session().getAttribute("SPRING_SECURITY_CONTEXT")).isNull();
        assertThat(browser.get("/entrar?cadastrado")).hasStatusOk().bodyText()
                .contains("<p id=\"mensagem\">Conta criada. Entre com seu e-mail e senha</p>")
                .contains("id=\"nav-entrar\"");

        MvcTestResult login = browser.login("ana.souza@exemplo.com", "minha senha");
        assertThat(login).hasStatus(302);
        assertThat(login.getResponse().getHeader("Location")).isEqualTo("/");
        MvcTestResult tickets = newBrowser().get("/meus-ingressos");
        assertThat(tickets).as("visitante continua sem acesso").hasStatus(302);
    }

    @Test
    void cadastroNuncaCriaOrganizador() {
        newBrowser().post("/cadastro", "name=Bia", "email=bia@exemplo.com", "password=segredo", "role=ORGANIZER");
        assertThat(jdbc.queryForObject("select role from users where email = 'bia@exemplo.com'", String.class))
                .isEqualTo("PARTICIPANT");
    }

    @Test
    void formularioVazioDa422ComAsTresMensagens() {
        String body = rejected(newBrowser().post("/cadastro", "name=", "email=", "password="));
        assertThat(body)
                .contains("<p class=\"erro\" id=\"erro-name\">Informe o nome</p>")
                .contains("<p class=\"erro\" id=\"erro-email\">Informe o e-mail</p>")
                .contains("<p class=\"erro\" id=\"erro-password\">" + PASSWORD_LENGTH + "</p>");
        assertThat(body.indexOf("erro-name")).isLessThan(body.indexOf("erro-email"));
        assertThat(body.indexOf("erro-email")).isLessThan(body.indexOf("erro-password"));
        assertThat(count()).isZero();
    }

    @Test
    void cadaMensagemCom422() {
        assertError("name=" + "a".repeat(101), "email=a@b.co", "password=segredo",
                "erro-name", "O nome deve ter até 100 caracteres");
        assertError("name=Ana", "email=ana@", "password=segredo", "erro-email", "E-mail inválido");
        assertError("name=Ana", "email=" + "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "."
                + "d".repeat(58) + ".com", "password=segredo", "erro-email", "E-mail inválido");
        assertError("name=Ana", "email=ana@exemplo.com", "password=12345", "erro-password", PASSWORD_LENGTH);
        assertError("name=Ana", "email=ana@exemplo.com", "password=" + "a".repeat(73), "erro-password", PASSWORD_LENGTH);
        assertError("name=Ana", "email=ana@exemplo.com", "password=" + "é".repeat(40), "erro-password",
                PASSWORD_LENGTH);
        assertThat(count()).isZero();
    }

    @Test
    void valoresDigitadosVoltamESenhaNao() {
        String body = rejected(newBrowser().post("/cadastro", "name=  Zé <b> \"Silva\"  ", "email=  ZE@ex ",
                "password=senha-secreta-123" + "x".repeat(60)));
        assertThat(body)
                .contains("value=\"  Zé &lt;b&gt; &quot;Silva&quot;  \"")
                .contains("value=\"  ZE@ex \"")
                .contains("<input type=\"password\" name=\"password\">")
                .doesNotContain("senha-secreta-123")
                .contains("<p class=\"erro\" id=\"erro-email\">E-mail inválido</p>")
                .contains("<p class=\"erro\" id=\"erro-password\">")
                .doesNotContain("id=\"erro-name\"");
    }

    @Test
    void emailDuplicadoExatoComMaiusculasOuDaSeed() {
        testUsers.create("Primeira", "dup@exemplo.com", "segredo", br.com.catraca.domain.Role.PARTICIPANT);
        testUsers.organizerA();
        assertError("name=Outra", "email=dup@exemplo.com", "password=segredo", "erro-email", "E-mail já cadastrado");
        assertError("name=Outra", "email=  DUP@Exemplo.Com  ", "password=segredo", "erro-email",
                "E-mail já cadastrado");
        assertError("name=Outra", "email=organizador.a@catraca.test", "password=segredo", "erro-email",
                "E-mail já cadastrado");
        assertThat(count()).as("a conta criada e as 3 da seed").isEqualTo(4);
    }

    @Test
    void duplicadoComOutrosErrosMostraTodos() {
        testUsers.participant();
        String body = rejected(newBrowser().post("/cadastro", "name=", "email=participante@catraca.test",
                "password=1"));
        assertThat(body)
                .contains("id=\"erro-name\">Informe o nome<")
                .contains("id=\"erro-email\">E-mail já cadastrado<")
                .contains("id=\"erro-password\">" + PASSWORD_LENGTH + "<");
    }

    @Test
    void logadoEmGetEPostDoCadastroVaiParaAVitrine() {
        var participant = testUsers.participant();
        MvcTestResult get = mvc.get().uri("/cadastro").with(testUsers.as(participant)).exchange();
        assertThat(get).hasStatus(302);
        assertThat(get.getResponse().getHeader("Location")).isEqualTo("/");

        MvcTestResult post = mvc.post().uri("/cadastro").with(testUsers.as(testUsers.organizerA())).with(csrf())
                .param("name", "Nova").param("email", "nova@exemplo.com").param("password", "segredo").exchange();
        assertThat(post).hasStatus(302);
        assertThat(post.getResponse().getHeader("Location")).isEqualTo("/");
        assertThat(jdbc.queryForObject("select count(*) from users where email = 'nova@exemplo.com'", Integer.class))
                .isZero();
    }

    @Test
    void postSemCsrfDa403() {
        assertThat(newBrowser().postWithoutCsrf("/cadastro", "name=Ana", "email=ana@exemplo.com", "password=segredo"))
                .hasStatus(403);
        assertThat(count()).isZero();
    }

    private void assertError(String name, String email, String password, String id, String message) {
        String body = rejected(newBrowser().post("/cadastro", name, email, password));
        assertThat(body).as(id + " " + message).contains("<p class=\"erro\" id=\"" + id + "\">" + message + "</p>");
    }

    private static String rejected(MvcTestResult result) {
        assertThat(result).hasStatus(422);
        assertThat(result).contentType().isCompatibleWith(MediaType.TEXT_HTML);
        String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(body).contains("<form id=\"form-cadastro\"").contains("<h1>Criar conta</h1>");
        return body;
    }

    private int count() {
        return jdbc.queryForObject("select count(*) from users", Integer.class);
    }
}
