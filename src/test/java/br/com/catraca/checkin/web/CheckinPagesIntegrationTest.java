package br.com.catraca.checkin.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.DomainFixtures;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Seção e rota do check-in pela web, com Spring Security, sessão, CSRF e flash reais: seção nos três
 * status do evento (D4), PRG com as cinco mensagens exatas uma vez só (D3), campo ausente, 404 da F02 para
 * o organizador B e para evento inexistente (R13) e as respostas da cadeia de segurança da F01.
 */
class CheckinPagesIntegrationTest extends IntegrationTestBase {

    private CurrentUser a;
    private CurrentUser b;
    private Event event;

    @BeforeEach
    void setUp() {
        a = testUsers.organizerA();
        b = testUsers.organizerB();
        event = fixtures.publishedEvent(a.id());
    }

    @Test
    void secaoComFormularioEmRascunhoPublicadoECancelado() {
        Event draft = fixtures.draftEvent(a.id());
        Event cancelled = fixtures.cancelledEvent(a.id(), 5, 10000);

        for (Event e : new Event[] {draft, event, cancelled}) {
            MvcTestResult page = mvc.get().uri("/organizador/eventos/" + e.getId()).with(testUsers.as(a)).exchange();
            assertThat(page).hasStatusOk();
            String section = section(body(page));
            assertThat(section).as("%s", e.getStatus())
                    .startsWith("<section class=\"secao-gestao\" id=\"secao-checkin\">")
                    .contains("<h2>Check-in</h2>")
                    .contains("<form id=\"checkin-form\" method=\"post\" action=\"/organizador/eventos/" + e.getId()
                            + "/checkin\">")
                    .contains("<label for=\"checkin-codigo\">Código do ingresso</label>")
                    .contains("name=\"code\"")
                    .contains("name=\"_csrf\"")
                    .contains("<button type=\"submit\">Validar entrada</button>")
                    .doesNotContain("checkin-mensagem");
        }
    }

    @Test
    void cincoResultadosPorPrgComAMensagemExataUmaVezSo() {
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Ticket pending = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Event toCancel = fixtures.publishedEvent(a.id());
        Ticket ofCancelled = fixtures.ticket(toCancel.getId(), TicketStatus.CONFIRMED);
        fixtures.cancel(toCancel.getId());
        BrowserSession browser = loggedIn(a);

        assertMessage(browser, event, confirmed.getCode(), "Entrada liberada");
        assertMessage(browser, event, confirmed.getCode(), "Ingresso já utilizado");
        assertMessage(browser, event, pending.getCode(), "Ingresso não confirmado");
        assertMessage(browser, event, "INEXIST1", "Ingresso inválido para este evento");
        assertMessage(browser, event, ofCancelled.getCode(), "Ingresso inválido para este evento");
        assertMessage(browser, toCancel, ofCancelled.getCode(), "Evento cancelado");
        assertMessage(browser, toCancel, confirmed.getCode(), "Ingresso inválido para este evento");

        assertThat(jdbc.queryForObject("select count(*) from tickets where checked_in_at is not null", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void campoCodeAusenteOuVazioEInvalido() {
        BrowserSession browser = loggedIn(a);
        String path = "/organizador/eventos/" + event.getId() + "/checkin";

        MvcTestResult post = browser.post(path);
        assertThat(post).hasStatus(302);
        assertThat(post.getResponse().getHeader("Location")).isEqualTo("/organizador/eventos/" + event.getId());
        assertThat(message(browser.get("/organizador/eventos/" + event.getId())))
                .isEqualTo("Ingresso inválido para este evento");

        assertMessage(browser, event, "", "Ingresso inválido para este evento");
        assertMessage(browser, event, "   ", "Ingresso inválido para este evento");
    }

    @Test
    void codigoNormalizadoPelaWeb() {
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        BrowserSession browser = loggedIn(a);

        assertMessage(browser, event, "  " + confirmed.getCode().toLowerCase(java.util.Locale.ROOT) + " ",
                "Entrada liberada");
        assertMessage(browser, event, confirmed.getCode(), "Ingresso já utilizado");
    }

    @Test
    void organizadorBEEventoInexistenteRecebem404SemDadosENadaEGravado() {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        String path = "/organizador/eventos/" + event.getId() + "/checkin";

        for (String code : new String[] {ticket.getCode(), ""}) {
            MvcTestResult result = mvc.post().uri(path).param("code", code).with(testUsers.as(b)).with(csrf())
                    .exchange();
            assertThat(result).hasStatus(404);
            assertThat(body(result)).contains("Evento não encontrado.")
                    .doesNotContain(event.getId())
                    .doesNotContain(DomainFixtures.EVENT_NAME)
                    .doesNotContain(DomainFixtures.EVENT_VENUE)
                    .doesNotContain(ticket.getCode())
                    .doesNotContain("secao-checkin");
        }
        MvcTestResult missing = mvc.post().uri("/organizador/eventos/evt_zzzzzzzz/checkin")
                .param("code", ticket.getCode()).with(testUsers.as(a)).with(csrf()).exchange();
        assertThat(missing).hasStatus(404);
        assertThat(body(missing)).contains("Evento não encontrado.").doesNotContain("evt_zzzzzzzz")
                .doesNotContain(ticket.getCode());

        // Pela sessão real do organizador B, também sem redirecionar e sem flash.
        BrowserSession browserB = loggedIn(b);
        MvcTestResult post = browserB.post(path, "code=" + ticket.getCode());
        assertThat(post).hasStatus(404);
        assertThat(post.getResponse().getHeader("Location")).isNull();

        assertThat(checkedIn(ticket)).as("ingresso intacto").isFalse();
        assertMessage(loggedIn(a), event, ticket.getCode(), "Entrada liberada");
    }

    @Test
    void participanteVisitanteESemCsrfBarradosPelaF01() {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        String path = "/organizador/eventos/" + event.getId() + "/checkin";

        MvcTestResult participant = mvc.post().uri(path).param("code", ticket.getCode())
                .with(testUsers.as(testUsers.participant())).with(csrf()).exchange();
        assertThat(participant).hasStatus(403);

        MvcTestResult visitor = newBrowser().post(path, "code=" + ticket.getCode());
        assertThat(visitor).hasStatus(302);
        assertThat(visitor.getResponse().getHeader("Location")).endsWith("/entrar");

        MvcTestResult withoutCsrf = loggedIn(a).postWithoutCsrf(path, "code=" + ticket.getCode());
        assertThat(withoutCsrf).hasStatus(403);

        MvcTestResult get = mvc.get().uri(path).with(testUsers.as(a)).exchange();
        assertThat(get).as("a rota não tem GET").hasStatus(405);

        assertThat(checkedIn(ticket)).as("ingresso intacto").isFalse();
    }

    // ---------------------------------------------------------------- apoio

    private BrowserSession loggedIn(CurrentUser user) {
        BrowserSession browser = newBrowser();
        assertThat(browser.loginAs(user)).hasStatus(302);
        return browser;
    }

    /** POST do check-in → 302 para a página de gestão; a carga seguinte mostra a mensagem; a outra, não. */
    private static void assertMessage(BrowserSession browser, Event event, String code, String expected) {
        String page = "/organizador/eventos/" + event.getId();
        MvcTestResult post = browser.post(page + "/checkin", "code=" + code);
        assertThat(post).as("[%s]", code).hasStatus(302);
        assertThat(post.getResponse().getHeader("Location")).isEqualTo(page);

        MvcTestResult first = browser.get(page);
        assertThat(first).hasStatusOk();
        assertThat(section(body(first))).as("[%s]", code)
                .contains("<p id=\"checkin-mensagem\">" + expected + "</p>");

        MvcTestResult second = browser.get(page);
        assertThat(body(second)).as("a mensagem aparece uma vez (PRG)").doesNotContain("checkin-mensagem");
    }

    private static String message(MvcTestResult page) {
        String body = body(page);
        String open = "<p id=\"checkin-mensagem\">";
        int start = body.indexOf(open);
        assertThat(start).as("checkin-mensagem na página").isNotNegative();
        return body.substring(start + open.length(), body.indexOf("</p>", start));
    }

    private boolean checkedIn(Ticket ticket) {
        Map<String, Object> row = jdbc.queryForMap("select checked_in_at from tickets where id = ?", ticket.getId());
        return row.get("checked_in_at") != null;
    }

    /**
     * Só a seção de check-in da página (outras features também entram na página de gestão), com os
     * espaços e quebras de linha reduzidos a um espaço.
     */
    private static String section(String body) {
        String flat = body.replaceAll("\\s+", " ");
        int start = flat.indexOf("<section class=\"secao-gestao\" id=\"secao-checkin\">");
        assertThat(start).as("secao-checkin na página").isNotNegative();
        return flat.substring(start, flat.indexOf("</section>", start) + "</section>".length());
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
