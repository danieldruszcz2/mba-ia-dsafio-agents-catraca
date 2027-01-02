package br.com.catraca.events.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventData;
import br.com.catraca.events.EventService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Ponto de extensão ManagementSection de ponta a ponta (CA-F02-07): as seções de teste (ordens 200
 * e 100) entram na página de gestão em ordem, dentro de secao-{key}, com evento, organizador, flash
 * e atributos de quem chama ManagementPage.render.
 */
class ManagementSectionIntegrationTest extends IntegrationTestBase {

    @Autowired
    EventService eventService;
    @Autowired
    ManagementSections sections;

    private CurrentUser a;
    private Event event;

    @BeforeEach
    void setUp() {
        a = testUsers.organizerA();
        event = eventService.create(a.id(), new EventData(TestSections.EVENT_PREFIX + " Jazz",
                clock.instant().plus(Duration.ofDays(10)), "Porão", 5, 10000));
    }

    @Test
    void secoesRegistradasNaSubida() {
        assertThat(sections.keys()).containsSubsequence("teste-b", "teste-a");
    }

    @Test
    void secoesAparecemEmOrdemDentroDeSecaoKeyComEventoEOrganizador() {
        String body = body(page(a, event.getId()));

        int b = body.indexOf("<section class=\"secao-gestao\" id=\"secao-teste-b\">");
        int aIndex = body.indexOf("<section class=\"secao-gestao\" id=\"secao-teste-a\">");
        assertThat(b).as("secao-teste-b").isPositive();
        assertThat(aIndex).as("secao-teste-a").isGreaterThan(b);
        assertThat(body.indexOf("id=\"evento-acoes\"")).isLessThan(b);

        String sectionB = body.substring(b, body.indexOf("</section>", b));
        assertThat(sectionB).contains("<h2>Seção B</h2>")
                .contains("<p id=\"teste-b-evento\">" + event.getId() + "</p>")
                .contains("<p id=\"teste-b-organizador\">Organizador A</p>")
                .contains("<p id=\"teste-b-viu-evento\">true</p>")
                .doesNotContain("teste-b-atributo")
                .doesNotContain("fragmento padrão");
        String sectionA = body.substring(aIndex, body.indexOf("</section>", aIndex));
        assertThat(sectionA).contains("<p id=\"teste-a-evento\">" + event.getId() + "</p>")
                .contains("<p id=\"teste-a-status\">DRAFT</p>")
                .contains("<p id=\"teste-a-organizador\">Organizador A</p>")
                .contains("action=\"/organizador/eventos/" + event.getId() + "/teste-flash\"")
                .contains("name=\"_csrf\"")
                .doesNotContain("teste-a-mensagem");
    }

    @Test
    void secaoLeFlashAttributeDeUmRedirect() {
        BrowserSession browser = newBrowser();
        browser.loginAs(a);

        MvcTestResult post = browser.post("/organizador/eventos/" + event.getId() + "/teste-flash",
                "message=Entrada liberada de teste");
        assertThat(post).hasStatus(302);
        assertThat(post.getResponse().getHeader("Location")).isEqualTo("/organizador/eventos/" + event.getId());

        MvcTestResult page = browser.get("/organizador/eventos/" + event.getId());
        assertThat(page).hasStatusOk().bodyText()
                .contains("<p id=\"teste-a-mensagem\">Entrada liberada de teste</p>");
        assertThat(browser.get("/organizador/eventos/" + event.getId())).bodyText()
                .as("flash vale uma vez").doesNotContain("teste-a-mensagem");
    }

    @Test
    void secaoLeFlashPostoDiretoNaRequisicao() {
        MvcTestResult page = mvc.get().uri("/organizador/eventos/" + event.getId()).with(testUsers.as(a))
                .flashAttr(TestSections.FLASH_A, "oi do flash").exchange();
        assertThat(page).hasStatusOk().bodyText().contains("<p id=\"teste-a-mensagem\">oi do flash</p>");
    }

    @Test
    void secaoLeAtributoPostoPorQuemChamaManagementPageRender() {
        MvcTestResult result = mvc.post().uri("/organizador/eventos/" + event.getId() + "/teste-render")
                .param("value", "valor do chamador").with(testUsers.as(a)).with(csrf()).exchange();
        assertThat(result).hasStatus(422).hasViewName(ManagementPage.VIEW).bodyText()
                .contains("<p id=\"teste-b-atributo\">valor do chamador</p>")
                .contains("<h1 id=\"evento-nome\">" + TestSections.EVENT_PREFIX + " Jazz</h1>");
    }

    @Test
    void renderDiretoDeOutroOrganizadorResponde404() {
        MvcTestResult result = mvc.post().uri("/organizador/eventos/" + event.getId() + "/teste-render")
                .param("value", "x").with(testUsers.as(testUsers.organizerB())).with(csrf()).exchange();
        assertThat(result).hasStatus(404).bodyText().contains("Evento não encontrado.")
                .doesNotContain(event.getId()).doesNotContain("teste-b");
    }

    @Test
    void appliesToFalsoOmiteAsSecoes() {
        Event other = fixtures.draftEvent(a.id()); // nome "Evento de teste": as seções de teste não se aplicam
        String body = body(page(a, other.getId()));
        // Só as seções de teste: seções de produção (painel, check-in) aparecem também em rascunho.
        assertThat(body).contains("id=\"evento-resumo\"").doesNotContain("secao-teste");
    }

    @Test
    void secoesRecebemOEventoCanceladoTambem() {
        eventService.publish(a.id(), event.getId());
        fixtures.cancel(event.getId());
        String body = body(page(a, event.getId()));
        assertThat(body).contains("<p id=\"teste-a-status\">CANCELLED</p>").contains("id=\"secao-teste-b\"");
    }

    private MvcTestResult page(CurrentUser user, String eventId) {
        MvcTestResult result = mvc.get().uri("/organizador/eventos/" + eventId).with(testUsers.as(user)).exchange();
        assertThat(result).hasStatusOk();
        return result;
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
