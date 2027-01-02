package br.com.catraca.sales.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Role;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Meus ingressos (F03.P4, R09, CA-F03-08, D6): todos os ingressos do participante, rótulos exatos do
 * PRD, mais recente primeiro, inclusive de evento cancelado; nunca compras da API.
 */
class MyTicketsIntegrationTest extends IntegrationTestBase {

    private static final Pattern ROW = Pattern.compile(
            "<tr data-ticket-id=\"(tkt_[a-z0-9]{8})\" data-event-id=\"(evt_[a-z0-9]{8})\">(.*?)</tr>", Pattern.DOTALL);
    private static final String NOTICE = "<p data-role=\"purchase-notice\">Compra recebida! O ingresso fica pendente "
            + "até a resposta do pagamento.</p>";

    private CurrentUser organizer;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
    }

    @Test
    void semIngressos() {
        MvcTestResult result = mvc.get().uri("/meus-ingressos").with(testUsers.as(participant)).exchange();
        assertThat(result).hasStatusOk();
        assertThat(body(result)).contains("<title>Meus ingressos · Catraca</title>")
                .contains("<p data-role=\"empty\">Você ainda não tem ingressos.</p>")
                .doesNotContain("data-ticket-id=").doesNotContain("data-role=\"purchase-notice\"");
    }

    @Test
    void rotulosExatosDosCincoStatus() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        for (TicketStatus status : List.of(TicketStatus.PENDING, TicketStatus.CONFIRMED, TicketStatus.DECLINED,
                TicketStatus.CANCELLED, TicketStatus.REFUNDED)) {
            clock.advance(Duration.ofMinutes(1));
            fixtures.storefrontTicket(event.getId(), participant.id(), status);
        }
        List<String> expected = List.of("estornado", "cancelado", "recusado", "confirmado", "pendente");

        List<String> labels = rows(page(participant)).stream().map(row -> col(row.html(), "status")).toList();

        assertThat(labels).containsExactlyElementsOf(expected);
    }

    @Test
    void colunasComEventoDataStatusCodigoEValorPago() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 12345);
        Ticket ticket = fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.CONFIRMED);
        jdbc.update("update events set price_cents = 99900 where id = ?", event.getId());

        List<Row> rows = rows(page(participant));

        assertThat(rows).hasSize(1);
        Row row = rows.getFirst();
        assertThat(row.ticketId()).isEqualTo(ticket.getId());
        assertThat(row.eventId()).isEqualTo(event.getId());
        assertThat(row.html()).contains("<td data-col=\"event\">Evento de teste</td>")
                .contains("<td data-col=\"starts-at\">29/01/2027 12:00</td>")
                .contains("<td data-col=\"status\">confirmado</td>")
                .contains("<td data-col=\"code\">" + ticket.getCode() + "</td>")
                .contains("<td data-col=\"price\">R$ 123,45</td>")
                .doesNotContain("check");
    }

    @Test
    void soOsPropriosIngressosDoMaisRecenteParaOMaisAntigo() {
        Event first = fixtures.publishedEvent(organizer.id(), 10, 10000);
        Event second = fixtures.publishedEvent(testUsers.organizerB().id(), 10, 20000);
        CurrentUser other = testUsers.newParticipant();

        Ticket oldest = fixtures.storefrontTicket(first.getId(), participant.id(), TicketStatus.CONFIRMED);
        clock.advance(Duration.ofSeconds(1));
        Ticket othersTicket = fixtures.storefrontTicket(first.getId(), other.id(), TicketStatus.PENDING);
        clock.advance(Duration.ofSeconds(1));
        Ticket middle = fixtures.storefrontTicket(second.getId(), participant.id(), TicketStatus.PENDING);
        clock.advance(Duration.ofSeconds(1));
        Ticket newest = fixtures.storefrontTicket(first.getId(), participant.id(), TicketStatus.DECLINED);

        assertThat(rows(page(participant)).stream().map(Row::ticketId))
                .containsExactly(newest.getId(), middle.getId(), oldest.getId());
        assertThat(rows(page(other)).stream().map(Row::ticketId)).containsExactly(othersTicket.getId());
    }

    @Test
    void mesmoInstanteDesempataPeloId() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ids.add(fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.PENDING).getId());
        }
        ids.sort((a, b) -> b.compareTo(a));

        assertThat(rows(page(participant)).stream().map(Row::ticketId)).containsExactlyElementsOf(ids);
    }

    @Test
    void incluiIngressoDeEventoCancelado() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.REFUNDED, TicketChannel.STOREFRONT,
                participant.id(), 10000, false);
        fixtures.cancel(event.getId());

        List<Row> rows = rows(page(participant));

        assertThat(rows).extracting(Row::ticketId).containsExactly(confirmed.getId());
        assertThat(col(rows.getFirst().html(), "status")).isEqualTo("estornado");
        assertThat(col(rows.getFirst().html(), "event")).isEqualTo("Evento de teste");
    }

    @Test
    void compraDaApiComOMesmoEmailNaoAparece() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        CurrentUser buyer = testUsers.create("Parceira", "parceiro@teste.catraca", "segredo123", Role.PARTICIPANT);
        Ticket partner = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED); // buyerEmail parceiro@teste.catraca
        assertThat(partner.getChannel()).isEqualTo(TicketChannel.PARTNER_API);
        assertThat(partner.getBuyerEmail()).isEqualTo(buyer.email());

        assertThat(body(page(buyer))).contains("Você ainda não tem ingressos.").doesNotContain(partner.getId());
    }

    @Test
    void avisoSoComCompraDoProprioParticipante() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        Ticket mine = fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.PENDING);
        Ticket others = fixtures.storefrontTicket(event.getId(), testUsers.newParticipant().id(), TicketStatus.PENDING);
        Ticket partner = fixtures.ticket(event.getId(), TicketStatus.PENDING);

        assertThat(body(page(participant, "?compra=" + mine.getId()))).contains(NOTICE);
        for (String param : List.of(others.getId(), partner.getId(), "tkt_naoexis", "", "<script>")) {
            String body = body(page(participant, "?compra=" + param));
            assertThat(body).as(param).doesNotContain("data-role=\"purchase-notice\"")
                    .doesNotContain(others.getId()).doesNotContain("<script>");
        }
        assertThat(body(page(participant))).doesNotContain("data-role=\"purchase-notice\"");
    }

    @Test
    void visitanteVaiParaOLogin() {
        MvcTestResult result = mvc.get().uri("/meus-ingressos").exchange();
        assertThat(result).hasStatus(302);
        assertThat(URI.create(result.getResponse().getHeader("Location")).getPath()).isEqualTo("/entrar");
    }

    @Test
    void organizadorRecebe403() {
        for (CurrentUser user : List.of(organizer, testUsers.organizerB())) {
            assertThat(mvc.get().uri("/meus-ingressos").with(testUsers.as(user)).exchange()).hasStatus(403);
        }
    }

    @Test
    void linkNoMenuDoParticipante() {
        assertThat(body(page(participant))).contains("href=\"/meus-ingressos\"");
    }

    // ---------------------------------------------------------------- apoio

    private MvcTestResult page(CurrentUser user) {
        return page(user, "");
    }

    private MvcTestResult page(CurrentUser user, String query) {
        MvcTestResult result = mvc.get().uri("/meus-ingressos" + query).with(testUsers.as(user)).exchange();
        assertThat(result).hasStatusOk();
        return result;
    }

    private static List<Row> rows(MvcTestResult result) {
        List<Row> rows = new ArrayList<>();
        Matcher matcher = ROW.matcher(body(result));
        while (matcher.find()) {
            rows.add(new Row(matcher.group(1), matcher.group(2), matcher.group(3)));
        }
        return rows;
    }

    private static String col(String rowHtml, String col) {
        Matcher matcher = Pattern.compile("<td data-col=\"" + col + "\">([^<]*)</td>").matcher(rowHtml);
        assertThat(matcher.find()).as("coluna %s", col).isTrue();
        return matcher.group(1);
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    record Row(String ticketId, String eventId, String html) {
    }
}
