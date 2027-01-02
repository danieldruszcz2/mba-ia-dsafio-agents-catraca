package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class CsrfEndpointIntegrationTest extends IntegrationTestBase {

    @Test
    void textoPuroNaoVazioParaVisitanteECriaASessao() throws Exception {
        BrowserSession browser = newBrowser();
        MvcTestResult result = browser.get("/csrf");
        assertThat(result).hasStatusOk();
        assertThat(result).contentType().isCompatibleWith(MediaType.TEXT_PLAIN);
        assertThat(result.getResponse().getContentType()).isEqualTo("text/plain;charset=UTF-8");
        String token = result.getResponse().getContentAsString();
        assertThat(token).isNotBlank().doesNotContain("<").doesNotContain("\n");
        assertThat(result.getRequest().getSession(false)).isNotNull();
    }

    @Test
    void tokenEAceitoNumPostDaMesmaSessao() {
        BrowserSession browser = newBrowser();
        String token = browser.csrfToken();
        MvcTestResult result = browser.postWithoutCsrf("/entrar", "email=ninguem@catraca.test", "password=x",
                "_csrf=" + token);
        assertThat(result).hasStatus(302);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/entrar?erro");
    }

    @Test
    void tokenDeOutraSessaoDa403() {
        String foreign = newBrowser().csrfToken();
        BrowserSession browser = newBrowser();
        browser.csrfToken();
        assertThat(browser.postWithoutCsrf("/entrar", "email=a@b.co", "password=x", "_csrf=" + foreign))
                .hasStatus(403);
    }

    @Test
    void semTokenDa403() {
        assertThat(newBrowser().postWithoutCsrf("/entrar", "email=a@b.co", "password=x")).hasStatus(403);
    }

    @Test
    void duasChamadasDaoValoresDiferentesEOsDoisSaoAceitos() {
        BrowserSession browser = newBrowser();
        String first = browser.csrfToken();
        String second = browser.csrfToken();
        assertThat(first).isNotEqualTo(second);
        assertThat(browser.postWithoutCsrf("/entrar", "email=a@b.co", "password=x", "_csrf=" + first)).hasStatus(302);
        assertThat(browser.postWithoutCsrf("/entrar", "email=a@b.co", "password=x", "_csrf=" + second)).hasStatus(302);
    }

    @Test
    void depoisDoLoginOTokenNovoFunciona() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.participant());
        MvcTestResult logout = browser.postWithoutCsrf("/sair", "_csrf=" + browser.csrfToken());
        assertThat(logout).hasStatus(302);
        assertThat(logout.getResponse().getHeader("Location")).isEqualTo("/entrar?saiu");
    }
}
