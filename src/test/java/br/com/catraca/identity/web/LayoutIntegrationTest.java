package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Layout e navegação por papel (spec F01.P5): ids, textos, destinos e ordem. */
class LayoutIntegrationTest extends IntegrationTestBase {

    private static final Pattern NAV_ID = Pattern.compile("id=\"(nav-[a-z-]+)\"");

    @Test
    void visitante() throws Exception {
        MvcTestResult result = mvc.get().uri("/entrar").exchange();
        String body = body(result);
        assertThat(navIds(body)).containsExactly("nav-vitrine", "nav-entrar", "nav-cadastrar");
        assertThat(body)
                .contains("<a id=\"nav-vitrine\" href=\"/\">Vitrine</a>")
                .contains("<a id=\"nav-entrar\" href=\"/entrar\">Entrar</a>")
                .contains("<a id=\"nav-cadastrar\" href=\"/cadastro\">Cadastrar</a>")
                .contains("<nav id=\"nav\">")
                .doesNotContain("Sair");
        assertThat(result).model().containsEntry(CurrentUserAdvice.MODEL_ATTRIBUTE, null);
    }

    @Test
    void participante() throws Exception {
        CurrentUser participant = testUsers.participant();
        MvcTestResult result = mvc.get().uri("/teste/layout").with(testUsers.as(participant)).exchange();
        String body = body(result);
        assertThat(navIds(body)).containsExactly("nav-vitrine", "nav-meus-ingressos", "nav-sair");
        assertThat(body)
                .contains("<a id=\"nav-meus-ingressos\" href=\"/meus-ingressos\">Meus ingressos</a>")
                .contains("<h1 id=\"pagina-de-teste\">")
                .doesNotContain("Área do organizador");
        assertLogoutForm(body);
        assertThat(result).model().containsEntry(CurrentUserAdvice.MODEL_ATTRIBUTE, participant);
    }

    @Test
    void organizador() throws Exception {
        CurrentUser organizer = testUsers.organizerA();
        MvcTestResult result = mvc.get().uri("/teste/layout").with(testUsers.as(organizer)).exchange();
        String body = body(result);
        assertThat(navIds(body)).containsExactly("nav-vitrine", "nav-organizador", "nav-sair");
        assertThat(body)
                .contains("<a id=\"nav-organizador\" href=\"/organizador\">Área do organizador</a>")
                .doesNotContain("Meus ingressos");
        assertLogoutForm(body);
        assertThat(result).model().containsEntry(CurrentUserAdvice.MODEL_ATTRIBUTE, organizer);
    }

    @Test
    void navegacaoComSessaoDeVerdade() throws Exception {
        var browser = newBrowser();
        browser.loginAs(testUsers.organizerB());
        assertThat(navIds(body(browser.get("/organizador")))).containsExactly("nav-vitrine", "nav-organizador", "nav-sair");
        browser.logout();
        assertThat(navIds(body(browser.get("/entrar")))).containsExactly("nav-vitrine", "nav-entrar", "nav-cadastrar");
    }

    @Test
    void paginaTemTituloEUmUnicoMain() throws Exception {
        String body = body(mvc.get().uri("/teste/layout").with(testUsers.as(testUsers.participant())).exchange());
        assertThat(body).contains("<html lang=\"pt-BR\">")
                .contains("<meta charset=\"UTF-8\">")
                .contains("<title>Teste do layout · Catraca</title>")
                .contains("href=\"/css/app.css\"");
        assertThat(body.split("<main", -1)).hasSize(2);
    }

    private static void assertLogoutForm(String body) {
        Matcher form = Pattern.compile("<form id=\"nav-sair\"[^>]*>(.*?)</form>", Pattern.DOTALL).matcher(body);
        assertThat(form.find()).as("formulário nav-sair").isTrue();
        assertThat(form.group(0)).contains("method=\"post\"").contains("action=\"/sair\"");
        assertThat(form.group(1)).containsPattern("<input type=\"hidden\" name=\"_csrf\" value=\"[^\"]+\"")
                .contains("<button type=\"submit\">Sair</button>");
    }

    private static List<String> navIds(String body) {
        List<String> ids = new ArrayList<>();
        Matcher matcher = NAV_ID.matcher(body);
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    private static String body(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk();
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
