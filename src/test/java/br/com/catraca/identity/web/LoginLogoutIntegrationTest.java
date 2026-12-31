package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import br.com.catraca.testsupport.TestUsers;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class LoginLogoutIntegrationTest extends IntegrationTestBase {

    /** Rota protegida sem dono: visitante → 302 /entrar; logado → 404. */
    private static final String PROTECTED = "/rota-protegida-sem-handler";

    @Test
    void organizadorVaiParaAAreaDoOrganizador() {
        MvcTestResult result = newBrowser().loginAs(testUsers.organizerA());
        assertThat(result).hasStatus(302);
        assertThat(path(result)).isEqualTo("/organizador");
    }

    @Test
    void participanteVaiParaAVitrine() {
        MvcTestResult result = newBrowser().loginAs(testUsers.participant());
        assertThat(result).hasStatus(302);
        assertThat(path(result)).isEqualTo("/");
    }

    @Test
    void voltaAPaginaGuardadaSemContinue() {
        BrowserSession browser = newBrowser();
        MvcTestResult denied = browser.get("/organizador");
        assertThat(denied).hasStatus(302);
        assertThat(path(denied)).isEqualTo("/entrar");

        MvcTestResult login = browser.loginAs(testUsers.organizerB());
        assertThat(login).hasStatus(302);
        assertThat(location(login)).doesNotContain("continue").doesNotContain(";jsessionid");
        assertThat(path(login)).isEqualTo("/organizador");
        assertThat(URI.create(location(login)).getQuery()).isNull();
    }

    @Test
    void postDeVisitanteNaoEGuardado() {
        CurrentUser participant = testUsers.participant();
        BrowserSession browser = newBrowser();
        assertThat(path(browser.post("/eventos/evt_qualquer/comprar", "cardNumber=4000000000000001")))
                .isEqualTo("/entrar");
        assertThat(path(browser.loginAs(participant))).isEqualTo("/");
    }

    @Test
    void falhaVaiParaEntrarComErroEMostraAMensagem() {
        testUsers.organizerA();
        BrowserSession browser = newBrowser();
        MvcTestResult result = browser.login("organizador.a@catraca.test", "senha-errada");
        assertThat(result).hasStatus(302);
        assertThat(location(result)).isEqualTo("/entrar?erro");

        assertThat(browser.get("/entrar?erro")).hasStatusOk().bodyText()
                .contains("<p id=\"erro-login\" class=\"erro\">E-mail ou senha inválidos</p>");
        assertThat(browser.get(PROTECTED)).hasStatus(302);
    }

    @Test
    void emailInexistenteTemAMesmaFalha() {
        MvcTestResult result = newBrowser().login("ninguem@catraca.test", TestUsers.PASSWORD);
        assertThat(result).hasStatus(302);
        assertThat(location(result)).isEqualTo("/entrar?erro");
    }

    @Test
    void emailComMaiusculasEEspacosEntra() {
        testUsers.organizerA();
        MvcTestResult result = newBrowser().login("  Organizador.A@Catraca.TEST ", TestUsers.PASSWORD);
        assertThat(result).hasStatus(302);
        assertThat(path(result)).isEqualTo("/organizador");
    }

    @Test
    void senhaComMaisDe72BytesEFalhaComumNaoErro500() {
        testUsers.participant();
        MvcTestResult tooLong = newBrowser().login("participante@catraca.test", "a".repeat(73));
        assertThat(tooLong).hasStatus(302);
        assertThat(location(tooLong)).isEqualTo("/entrar?erro");

        MvcTestResult accented = newBrowser().login("participante@catraca.test", "é".repeat(40));
        assertThat(accented).hasStatus(302);
        assertThat(location(accented)).isEqualTo("/entrar?erro");

        MvcTestResult unknown = newBrowser().login("ninguem@catraca.test", "a".repeat(100));
        assertThat(location(unknown)).isEqualTo("/entrar?erro");
    }

    @Test
    void idDaSessaoMudaNoLogin() {
        BrowserSession browser = newBrowser();
        browser.get("/entrar");
        String before = browser.session().getId();
        browser.loginAs(testUsers.participant());
        assertThat(browser.session().getId()).isNotEqualTo(before);
    }

    @Test
    void logoutVaiParaEntrarComSaiuEEncerraASessao() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.organizerA());
        assertThat(browser.get(PROTECTED)).hasStatus(404);

        MvcTestResult logout = browser.logout();
        assertThat(logout).hasStatus(302);
        assertThat(location(logout)).isEqualTo("/entrar?saiu");
        assertThat(logout.getResponse().getCookie("JSESSIONID")).isNotNull()
                .satisfies(cookie -> assertThat(cookie.getMaxAge()).isZero());

        assertThat(browser.get("/entrar?saiu")).hasStatusOk().bodyText()
                .contains("<p id=\"mensagem\">Você saiu da sua conta</p>");
        MvcTestResult after = browser.get("/organizador");
        assertThat(after).hasStatus(302);
        assertThat(path(after)).isEqualTo("/entrar");
    }

    @Test
    void logoutSemCsrfDa403EASessaoContinua() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.organizerA());

        assertThat(browser.postWithoutCsrf("/sair")).hasStatus(403);
        assertThat(browser.postWithoutCsrf("/sair", "_csrf=invalido")).hasStatus(403);

        assertThat(browser.get(PROTECTED)).hasStatus(404);
    }

    @Test
    void logadoEmGetEntrarVaiParaAVitrine() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.participant());
        MvcTestResult result = browser.get("/entrar");
        assertThat(result).hasStatus(302);
        assertThat(path(result)).isEqualTo("/");
    }

    @Test
    void paginaDeLoginTemOFormulario() {
        assertThat(newBrowser().get("/entrar")).hasStatusOk().bodyText()
                .contains("<h1>Entrar</h1>")
                .contains("id=\"form-entrar\"")
                .contains("name=\"email\"")
                .contains("type=\"password\"")
                .contains("name=\"_csrf\"")
                .contains("href=\"/cadastro\"")
                .doesNotContain("E-mail ou senha inválidos")
                .doesNotContain("Você saiu da sua conta");
    }

    @Test
    void nenhumLocationTemJsessionid() {
        BrowserSession browser = newBrowser();
        for (MvcTestResult result : new MvcTestResult[] {
                browser.get("/organizador"),
                browser.loginAs(testUsers.organizerA()),
                browser.get("/entrar"),
                browser.logout()}) {
            assertThat(location(result)).doesNotContainIgnoringCase("jsessionid");
        }
    }

    static String location(MvcTestResult result) {
        String location = result.getResponse().getHeader("Location");
        assertThat(location).as("Location").isNotNull();
        return location;
    }

    /** Caminho do Location (o MockMvc devolve URL completa para a página guardada e caminho para o resto). */
    static String path(MvcTestResult result) {
        return URI.create(location(result)).getPath();
    }
}
