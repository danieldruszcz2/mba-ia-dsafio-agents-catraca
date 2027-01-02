package br.com.catraca.partner.web;

import static br.com.catraca.partner.web.PartnerApiTestSupport.APPROVE_FAST;
import static br.com.catraca.partner.web.PartnerApiTestSupport.APPROVE_SLOW;
import static br.com.catraca.partner.web.PartnerApiTestSupport.DECLINE_FAST;
import static br.com.catraca.partner.web.PartnerApiTestSupport.DECLINE_SLOW;
import static br.com.catraca.partner.web.PartnerApiTestSupport.HEADER;
import static br.com.catraca.partner.web.PartnerApiTestSupport.KEY;
import static br.com.catraca.partner.web.PartnerApiTestSupport.array;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertError;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertJson;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertStateless;
import static br.com.catraca.partner.web.PartnerApiTestSupport.object;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PaymentWorker;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseService;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * GET /api/partner/tickets/{ticketId} (CA-F04-04, CX-06, CX-07): exatamente os 5 campos, os 5 status
 * da API, checkedIn, ingresso de qualquer canal e a resposta do gateway aplicada pelo worker.
 */
class PartnerTicketsApiIntegrationTest extends IntegrationTestBase {

    @Autowired
    PaymentWorker worker;
    @Autowired
    PurchaseService purchaseService;

    private CurrentUser organizer;
    private Event event;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
        event = fixtures.publishedEvent(organizer.id(), 10, 10000);
    }

    @Test
    void respondeComExatamenteOsCincoCamposETiposCertos() {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.PENDING);

        MvcTestResult result = get(ticket.getId());

        assertThat(result).hasStatusOk();
        assertJson(result, "ingresso");
        assertStateless(result, "ingresso");
        Map<String, Object> body = object(result);
        assertThat(body.keySet()).containsExactlyInAnyOrder("ticketId", "code", "eventId", "status", "checkedIn");
        assertThat(body.get("ticketId")).isEqualTo(ticket.getId());
        assertThat(body.get("code")).isEqualTo(ticket.getCode());
        assertThat(body.get("eventId")).isEqualTo(event.getId());
        assertThat(body.get("status")).isEqualTo("pending");
        assertThat(body.get("checkedIn")).isEqualTo(Boolean.FALSE);
    }

    @ParameterizedTest
    @CsvSource({"PENDING, pending", "CONFIRMED, confirmed", "DECLINED, declined", "CANCELLED, cancelled",
            "REFUNDED, refunded"})
    void cadaStatusSaiEmMinusculas(TicketStatus status, String expected) {
        Ticket ticket = fixtures.ticket(event.getId(), status);
        Map<String, Object> body = object(get(ticket.getId()));
        assertThat(body.get("status")).isEqualTo(expected);
        assertThat(body.get("checkedIn")).isEqualTo(Boolean.FALSE);
    }

    @Test
    void checkInNaoMudaOStatusEAparecemComoCheckedIn() {
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        assertThat(object(get(confirmed.getId())).get("checkedIn")).isEqualTo(Boolean.FALSE);

        fixtures.checkIn(confirmed.getId());
        Map<String, Object> body = object(get(confirmed.getId()));
        assertThat(body.get("status")).isEqualTo("confirmed");
        assertThat(body.get("checkedIn")).isEqualTo(Boolean.TRUE);

        Ticket refunded = fixtures.ticket(event.getId(), TicketStatus.REFUNDED, TicketChannel.PARTNER_API, null,
                10000, true);
        Map<String, Object> refundedBody = object(get(refunded.getId()));
        assertThat(refundedBody.get("status")).isEqualTo("refunded");
        assertThat(refundedBody.get("checkedIn")).isEqualTo(Boolean.TRUE);
    }

    @Test
    void ingressoCompradoNaVitrineEConsultado() {
        CurrentUser participant = testUsers.participant();
        PurchaseResult result = purchaseService.purchase(
                PurchaseCommand.storefront(event.getId(), participant.id(), participant.email(), APPROVE_SLOW));
        assertThat(result).isInstanceOf(PurchaseResult.Accepted.class);
        PurchaseResult.Accepted accepted = (PurchaseResult.Accepted) result;

        Map<String, Object> body = object(get(accepted.ticketId()));
        assertThat(body).containsEntry("ticketId", accepted.ticketId()).containsEntry("code", accepted.code())
                .containsEntry("eventId", event.getId()).containsEntry("status", "pending")
                .containsEntry("checkedIn", false);
    }

    @Test
    void ingressoCompradoPelaPaginaDaVitrineEConsultadoComOMesmoCodigo() {
        CurrentUser participant = testUsers.participant();
        BrowserSession browser = newBrowser();
        browser.loginAs(participant);
        MvcTestResult purchase = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=" + APPROVE_SLOW);
        assertThat(purchase).hasStatus(302);
        String location = purchase.getResponse().getHeader("Location");
        String ticketId = location.substring(location.indexOf("compra=") + "compra=".length());
        assertThat(ticketId).matches("^tkt_[a-z0-9]{8}$");

        Map<String, Object> row = jdbc.queryForMap("select code, channel, participant_id from tickets where id = ?",
                ticketId);
        assertThat(row.get("channel")).isEqualTo("STOREFRONT");
        assertThat(row.get("participant_id")).isNotNull();
        Map<String, Object> body = object(get(ticketId));
        assertThat(body).containsEntry("ticketId", ticketId).containsEntry("code", row.get("code"))
                .containsEntry("eventId", event.getId()).containsEntry("status", "pending")
                .containsEntry("checkedIn", false);
    }

    @Test
    void respostaDoGatewayAplicadaPeloWorkerAparece() {
        String approved = buy(event.getId(), APPROVE_FAST);
        String declined = buy(event.getId(), DECLINE_FAST);
        String approvedSlow = buy(event.getId(), APPROVE_SLOW);
        String declinedSlow = buy(event.getId(), DECLINE_SLOW);
        for (String ticketId : List.of(approved, declined, approvedSlow, declinedSlow)) {
            assertThat(object(get(ticketId)).get("status")).as(ticketId).isEqualTo("pending");
        }

        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));

        assertThat(object(get(approved)).get("status")).isEqualTo("confirmed");
        assertThat(object(get(declined)).get("status")).isEqualTo("declined");
        assertThat(object(get(approvedSlow)).get("status")).isEqualTo("confirmed");
        assertThat(object(get(declinedSlow)).get("status")).isEqualTo("declined");
    }

    @Test
    void recusaLentaLiberaAVagaNaListagemENaCompra() {
        Event single = fixtures.publishedEvent(organizer.id(), 1, 8000);
        String slow = buy(single.getId(), DECLINE_SLOW);
        assertThat(availableSeats(single.getId())).isEqualTo(0);
        assertError(purchase(single.getId(), APPROVE_FAST), 409, "sold_out", "esgotado com a compra pendente");

        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));

        assertThat(object(get(slow)).get("status")).isEqualTo("declined");
        assertThat(availableSeats(single.getId())).isEqualTo(1);
        assertThat(purchase(single.getId(), APPROVE_FAST)).hasStatus(202);
    }

    @Test
    void ingressoInexistenteOuIdEmFormatoQualquerResponde404() {
        for (String id : List.of("tkt_naoexis", "tkt_00000000", "qualquer-coisa", "TKT_ABCDEFGH",
                "x".repeat(60), event.getId())) {
            assertError(get(id), 404, "ticket_not_found", id);
        }
    }

    private MvcTestResult get(String ticketId) {
        return mvc.get().uri("/api/partner/tickets/{id}", ticketId).header(HEADER, KEY).exchange();
    }

    private MvcTestResult purchase(String eventId, String card) {
        return mvc.post().uri("/api/partner/events/{id}/purchases", eventId).header(HEADER, KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buyerEmail\":\"parceiro@example.com\",\"cardNumber\":\"" + card + "\"}")
                .exchange();
    }

    private String buy(String eventId, String card) {
        MvcTestResult result = purchase(eventId, card);
        assertThat(result).hasStatus(202);
        return (String) object(result).get("ticketId");
    }

    private Object availableSeats(String eventId) {
        return array(mvc.get().uri("/api/partner/events").header(HEADER, KEY).exchange()).stream()
                .filter(item -> eventId.equals(item.get("id"))).findFirst().orElseThrow().get("availableSeats");
    }
}
