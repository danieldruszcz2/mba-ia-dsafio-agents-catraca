package br.com.catraca.checkin;

import static br.com.catraca.checkin.CheckinTestData.APPROVE_FAST;
import static br.com.catraca.checkin.CheckinTestData.APPROVE_SLOW;
import static br.com.catraca.checkin.CheckinTestData.DECLINE_FAST;
import static br.com.catraca.checkin.CheckinTestData.PARTNER_EMAIL;
import static br.com.catraca.checkin.CheckinTestData.buy;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventData;
import br.com.catraca.events.EventService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.GatewayProperties;
import br.com.catraca.sales.PaymentWorker;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseService;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * CX-08 e CX-09 de ponta a ponta nos gates, pelos caminhos reais: eventos pelo EventService da F02,
 * compras pela vitrine da F03 (POST /eventos/{id}/comprar) com a resposta do gateway aplicada pelo worker
 * (relógio avançado), códigos lidos em Meus ingressos e check-in por HTTP com a sessão real do organizador
 * (BrowserSession). Compras de canal PARTNER_API pelo PurchaseService, o mesmo que a F04 usa.
 */
class CheckinFlowIntegrationTest extends IntegrationTestBase {

    private static final Pattern PURCHASE_LOCATION = Pattern.compile("^/meus-ingressos\\?compra=(tkt_[a-z0-9]{8})$");

    @Autowired
    EventService eventService;
    @Autowired
    PurchaseService purchases;
    @Autowired
    PaymentWorker worker;
    @Autowired
    GatewayProperties gateway;

    private CheckinTestData data;
    private CurrentUser a;
    private BrowserSession organizer;
    private BrowserSession buyer;

    @BeforeEach
    void setUp() {
        data = new CheckinTestData(jdbc);
        a = testUsers.organizerA();
        organizer = loggedIn(a);
        buyer = loggedIn(testUsers.participant());
    }

    /** CX-09 pela vitrine e CX-08 (código de outro evento; organizador B pela URL direta). */
    @Test
    void comprasDaVitrineEOCheckinDoOrganizador() {
        Event ea = publish("Show do fluxo", 10);
        Event ea2 = publish("Outro show do fluxo", 5);
        String confirmed = purchase(ea, APPROVE_FAST);
        String declined = purchase(ea, DECLINE_FAST);
        String pending = purchase(ea, APPROVE_SLOW);
        String ofOther = purchase(ea2, APPROVE_FAST);
        applyFastGatewayResponses();

        String myTickets = body(buyer.get("/meus-ingressos"));
        assertThat(col(myTickets, confirmed, "status")).isEqualTo("confirmado");
        assertThat(col(myTickets, declined, "status")).isEqualTo("recusado");
        assertThat(col(myTickets, pending, "status")).isEqualTo("pendente");
        assertThat(col(myTickets, ofOther, "status")).isEqualTo("confirmado");

        assertThat(checkin(ea, col(myTickets, confirmed, "code"))).isEqualTo("Entrada liberada");
        assertThat(checkin(ea, col(myTickets, confirmed, "code"))).isEqualTo("Ingresso já utilizado");
        assertThat(checkin(ea, col(myTickets, pending, "code"))).isEqualTo("Ingresso não confirmado");
        assertThat(checkin(ea, col(myTickets, declined, "code"))).isEqualTo("Ingresso não confirmado");
        assertThat(checkin(ea, col(myTickets, declined, "code"))).as("recusado nunca vira já utilizado")
                .isEqualTo("Ingresso não confirmado");
        assertThat(checkin(ea, col(myTickets, ofOther, "code"))).as("código de outro evento de A")
                .isEqualTo("Ingresso inválido para este evento");
        assertThat(checkin(ea2, col(myTickets, ofOther, "code"))).isEqualTo("Entrada liberada");

        // O check-in não muda o status: Meus ingressos continua "confirmado".
        assertThat(col(body(buyer.get("/meus-ingressos")), confirmed, "status")).isEqualTo("confirmado");
        assertThat(data.status(confirmed)).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.checkedInAt(confirmed)).isEqualTo(clock.instant());
        assertThat(data.checkedInAt(pending)).isNull();
        assertThat(data.checkedInAt(declined)).isNull();

        // Organizador B na URL do evento de A: 404, sem dado nenhum, e nada é gravado.
        Event eb = eventService.publish(testUsers.organizerB().id(), eventService.create(testUsers.organizerB().id(),
                new EventData("Show do B", clock.instant().plus(Duration.ofDays(20)), "Bar B", 5, 5000)).getId());
        BrowserSession organizerB = loggedIn(testUsers.organizerB());
        String notFoundCode = col(myTickets, ofOther, "code");
        MvcTestResult post = organizerB.post("/organizador/eventos/" + ea.getId() + "/checkin", "code=" + notFoundCode);
        assertThat(post).hasStatus(404);
        assertThat(body(post)).contains("Evento não encontrado.").doesNotContain(ea.getId())
                .doesNotContain("Show do fluxo");
        assertThat(organizerB.get("/organizador/eventos/" + ea.getId())).hasStatus(404);
        // No próprio evento de B, o código de A é inválido.
        assertThat(checkin(organizerB, eb, col(myTickets, confirmed, "code")))
                .isEqualTo("Ingresso inválido para este evento");
        assertThat(data.checkedInCount()).isEqualTo(2);
    }

    /** CX-09, "o mesmo vale para ingressos comprados pela API": canal PARTNER_API pelo PurchaseService. */
    @Test
    void ingressosDaApiPeloMesmoCaminho() {
        Event ea = publish("Show com parceiro", 10);
        PurchaseResult.Accepted approve = buy(purchases, PurchaseCommand.partner(ea.getId(), PARTNER_EMAIL,
                APPROVE_FAST));
        PurchaseResult.Accepted decline = buy(purchases, PurchaseCommand.partner(ea.getId(), PARTNER_EMAIL,
                DECLINE_FAST));
        PurchaseResult.Accepted slow = buy(purchases, PurchaseCommand.partner(ea.getId(), PARTNER_EMAIL,
                APPROVE_SLOW));
        applyFastGatewayResponses();
        assertThat(data.ticketRow(approve.ticketId())).containsEntry("channel", "PARTNER_API")
                .containsEntry("participant_id", null);

        assertThat(checkin(ea, approve.code())).isEqualTo("Entrada liberada");
        assertThat(checkin(ea, approve.code())).isEqualTo("Ingresso já utilizado");
        assertThat(checkin(ea, decline.code())).isEqualTo("Ingresso não confirmado");
        assertThat(checkin(ea, slow.code())).isEqualTo("Ingresso não confirmado");

        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));
        assertThat(checkin(ea, slow.code())).as("pendente confirmado depois").isEqualTo("Entrada liberada");
        assertThat(data.status(approve.ticketId())).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.checkedInAt(decline.ticketId())).isNull();
    }

    // ---------------------------------------------------------------- apoio

    private Event publish(String name, int capacity) {
        Event event = eventService.create(a.id(), new EventData(name, clock.instant().plus(Duration.ofDays(20)),
                "Bar do fluxo", capacity, 10000));
        return eventService.publish(a.id(), event.getId());
    }

    /** Compra pela vitrine (participante logado): 302 para Meus ingressos com o id do ingresso. */
    private String purchase(Event event, String card) {
        MvcTestResult result = buyer.post("/eventos/" + event.getId() + "/comprar", "cardNumber=" + card);
        assertThat(result).hasStatus(302);
        Matcher matcher = PURCHASE_LOCATION.matcher(result.getResponse().getHeader("Location"));
        assertThat(matcher.matches()).isTrue();
        return matcher.group(1);
    }

    /** Leva o relógio além do atraso rápido (escalado) e aplica as respostas vencidas; as lentas seguem pendentes. */
    private void applyFastGatewayResponses() {
        assertThat(gateway.delayScale()).isPositive();
        clock.advance(Duration.ofMillis(Math.round(4000 * gateway.delayScale()) + 1));
        worker.processDueJobs();
    }

    private String checkin(Event event, String code) {
        return checkin(organizer, event, code);
    }

    /** POST do check-in e a carga seguinte da página de gestão (PRG) → texto de checkin-mensagem. */
    private static String checkin(BrowserSession browser, Event event, String code) {
        String page = "/organizador/eventos/" + event.getId();
        MvcTestResult post = browser.post(page + "/checkin", "code=" + code);
        assertThat(post).hasStatus(302);
        assertThat(post.getResponse().getHeader("Location")).isEqualTo(page);
        String body = body(browser.get(page));
        Matcher matcher = Pattern.compile("<p id=\"checkin-mensagem\">([^<]*)</p>").matcher(body);
        assertThat(matcher.find()).as("checkin-mensagem depois do POST").isTrue();
        return matcher.group(1);
    }

    private BrowserSession loggedIn(CurrentUser user) {
        BrowserSession browser = newBrowser();
        assertThat(browser.loginAs(user)).hasStatus(302);
        return browser;
    }

    private static String col(String myTickets, String ticketId, String col) {
        Matcher row = Pattern.compile("(?s)<tr data-ticket-id=\"" + ticketId + "\"[^>]*>(.*?)</tr>").matcher(myTickets);
        assertThat(row.find()).as("linha de %s em Meus ingressos", ticketId).isTrue();
        Matcher cell = Pattern.compile("<td data-col=\"" + col + "\">([^<]*)</td>").matcher(row.group(1));
        assertThat(cell.find()).as("coluna %s", col).isTrue();
        return cell.group(1);
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
