package br.com.catraca.partner.web;

import static br.com.catraca.partner.web.PartnerApiTestSupport.APPROVE_FAST;
import static br.com.catraca.partner.web.PartnerApiTestSupport.APPROVE_SLOW;
import static br.com.catraca.partner.web.PartnerApiTestSupport.CODE_PATTERN;
import static br.com.catraca.partner.web.PartnerApiTestSupport.HEADER;
import static br.com.catraca.partner.web.PartnerApiTestSupport.KEY;
import static br.com.catraca.partner.web.PartnerApiTestSupport.TICKET_ID_PATTERN;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertError;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertJson;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertStateless;
import static br.com.catraca.partner.web.PartnerApiTestSupport.body;
import static br.com.catraca.partner.web.PartnerApiTestSupport.object;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * POST /api/partner/events/{eventId}/purchases (CA-F04-02, CA-F04-03, CA-F04-06, CX-05, CX-06):
 * 202 pendente pelo PurchaseService da F03, sem conta de participante; 422 → 404 → 409 nessa ordem.
 */
class PartnerPurchaseApiIntegrationTest extends IntegrationTestBase {

    private static final String JSON = "application/json";
    private static final String VALID = "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000001\"}";
    private static final String INVALID = "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"123\"}";

    private CurrentUser organizer;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
    }

    @Test
    void compraValidaResponde202PendenteComExatamenteTresCampos() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);

        MvcTestResult result = purchase(event.getId(), JSON, VALID);

        assertThat(result).hasStatus(202);
        assertJson(result, "202");
        assertStateless(result, "202");
        Map<String, Object> response = object(result);
        assertThat(response.keySet()).containsExactlyInAnyOrder("ticketId", "code", "status");
        assertThat(response.get("status")).isEqualTo("pending");
        assertThat(response.get("ticketId")).isInstanceOf(String.class).asString().matches(TICKET_ID_PATTERN);
        assertThat(response.get("code")).isInstanceOf(String.class).asString().matches(CODE_PATTERN);

        Map<String, Object> row = jdbc.queryForMap("select * from tickets where id = ?", response.get("ticketId"));
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("channel")).isEqualTo("PARTNER_API");
        assertThat(row.get("participant_id")).isNull();
        assertThat(row.get("event_id")).isEqualTo(event.getId());
        assertThat(row.get("code")).isEqualTo(response.get("code"));
        assertThat(row.get("buyer_email")).isEqualTo("ana@example.com");
        assertThat(row.get("card_last4")).isEqualTo("0001");
        assertThat(((Number) row.get("price_cents")).longValue()).isEqualTo(10000L);
        assertThat(jdbc.queryForObject("select count(*) from payment_jobs where ticket_id = ?", Integer.class,
                response.get("ticketId"))).isEqualTo(1);
    }

    @Test
    void campoExtraEIgnorado() {
        Event event = fixtures.publishedEvent(organizer.id());
        MvcTestResult result = purchase(event.getId(), JSON,
                "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000003\",\"origem\":\"parceiro-x\"}");
        assertThat(result).hasStatus(202);
        assertThat(object(result).keySet()).containsExactlyInAnyOrder("ticketId", "code", "status");
        assertThat(jdbc.queryForObject("select card_last4 from tickets where event_id = ?", String.class,
                event.getId())).isEqualTo("0003");
    }

    @Test
    void compraOcupaVagaNaListagem() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        assertThat(purchase(event.getId(), JSON, VALID)).hasStatus(202);
        MvcTestResult list = mvc.get().uri("/api/partner/events").header(HEADER, KEY).exchange();
        assertThat(body(list)).contains("\"availableSeats\":2");
    }

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("sem buyerEmail", JSON, "{\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("sem cardNumber", JSON, "{\"buyerEmail\":\"ana@example.com\"}"),
                Arguments.of("objeto vazio", JSON, "{}"),
                Arguments.of("buyerEmail null", JSON, "{\"buyerEmail\":null,\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("cardNumber null", JSON, "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":null}"),
                Arguments.of("e-mail sem arroba", JSON,
                        "{\"buyerEmail\":\"ana.example.com\",\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("e-mail sem domínio", JSON, "{\"buyerEmail\":\"ana@\",\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("e-mail vazio", JSON, "{\"buyerEmail\":\"\",\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("e-mail só com espaços", JSON, "{\"buyerEmail\":\"   \",\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("cartão com 15 dígitos", JSON,
                        "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"400000000000001\"}"),
                Arguments.of("cartão com 17 dígitos", JSON,
                        "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"40000000000000011\"}"),
                Arguments.of("cartão com letra", JSON,
                        "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"400000000000000A\"}"),
                Arguments.of("cartão com espaços", JSON,
                        "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000 0000 0000 0001\"}"),
                Arguments.of("cartão vazio", JSON, "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"\"}"),
                Arguments.of("cartão como número JSON", JSON,
                        "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":4000000000000001}"),
                Arguments.of("e-mail como booleano", JSON, "{\"buyerEmail\":true,\"cardNumber\":\"4000000000000001\"}"),
                Arguments.of("array", JSON, "[]"),
                Arguments.of("string JSON", JSON, "\"x\""),
                Arguments.of("null JSON", JSON, "null"),
                Arguments.of("JSON malformado", JSON, "{\"buyerEmail\":\"ana@example.com\","),
                Arguments.of("corpo vazio", JSON, ""),
                Arguments.of("Content-Type text/plain", "text/plain", VALID),
                Arguments.of("Content-Type de formulário", "application/x-www-form-urlencoded", VALID),
                Arguments.of("sem Content-Type", null, VALID));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void corpoInvalidoResponde422SemCriarIngresso(String description, String contentType, String content) {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);

        MvcTestResult result = purchase(event.getId(), contentType, content);

        assertError(result, 422, "invalid_request", description);
        assertThat(ticketCount(event.getId())).as(description).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payment_jobs", Integer.class)).isZero();
    }

    @Test
    void eventoForaDeVendaResponde404() {
        Event draft = fixtures.draftEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        for (String eventId : List.of("evt_00000000", "evt_inexist", "qualquer-coisa", draft.getId(),
                cancelled.getId())) {
            assertError(purchase(eventId, JSON, VALID), 404, "event_not_available", eventId);
            assertThat(ticketCount(eventId)).as(eventId).isZero();
        }
    }

    @Test
    void eventoEsgotadoResponde409() {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        assertThat(purchase(event.getId(), JSON, VALID)).hasStatus(202);

        assertError(purchase(event.getId(), JSON, VALID), 409, "sold_out", "esgotado");
        assertThat(ticketCount(event.getId())).isEqualTo(1);
    }

    @Test
    void recusadoNaoOcupaVagaECanceladoEEstornadoTambemNao() {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(event.getId(), TicketStatus.DECLINED);
        fixtures.ticket(event.getId(), TicketStatus.CANCELLED);
        fixtures.ticket(event.getId(), TicketStatus.REFUNDED);

        assertThat(purchase(event.getId(), JSON, VALID)).hasStatus(202);
        assertError(purchase(event.getId(), JSON, VALID), 409, "sold_out", "esgotado depois da compra");
    }

    @Test
    void matrizDaOrdemDosErros() {
        Event draft = fixtures.draftEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        Event soldOut = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(soldOut.getId(), TicketStatus.PENDING);

        for (String eventId : List.of("evt_00000000", draft.getId(), cancelled.getId(), soldOut.getId())) {
            assertError(purchase(eventId, JSON, INVALID), 422, "invalid_request", "corpo inválido em " + eventId);
            assertError(purchase(eventId, "text/plain", "x"), 422, "invalid_request", "text/plain em " + eventId);
        }
        for (String eventId : List.of("evt_00000000", draft.getId(), cancelled.getId())) {
            assertError(purchase(eventId, JSON, VALID), 404, "event_not_available", "corpo válido em " + eventId);
        }
        assertError(purchase(soldOut.getId(), JSON, VALID), 409, "sold_out", "corpo válido em esgotado");
        assertThat(jdbc.queryForObject("select count(*) from tickets", Integer.class)).isEqualTo(1);
    }

    @Test
    void compraComEmailDeParticipanteNaoFicaLigadaAConta() {
        CurrentUser participant = testUsers.participant();
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);

        MvcTestResult result = purchase(event.getId(), JSON,
                "{\"buyerEmail\":\"" + participant.email() + "\",\"cardNumber\":\"" + APPROVE_SLOW + "\"}");
        assertThat(result).hasStatus(202);
        String ticketId = (String) object(result).get("ticketId");
        String code = (String) object(result).get("code");

        Map<String, Object> row = jdbc.queryForMap("select * from tickets where id = ?", ticketId);
        assertThat(row.get("participant_id")).isNull();
        assertThat(row.get("channel")).isEqualTo("PARTNER_API");
        assertThat(row.get("buyer_email")).isEqualTo(participant.email());

        BrowserSession browser = newBrowser();
        browser.loginAs(participant);
        MvcTestResult myTickets = browser.get("/meus-ingressos");
        assertThat(myTickets).hasStatusOk();
        assertThat(body(myTickets)).doesNotContain(ticketId).doesNotContain(code);
        assertThat(jdbc.queryForObject(
                "select count(*) from tickets where channel = 'PARTNER_API' and participant_id is not null",
                Integer.class)).isZero();
    }

    @Test
    void compraNaoPrecisaDeCookieNemCsrfENaoCriaSessao() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        MvcTestResult result = purchase(event.getId(), JSON,
                "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"" + APPROVE_FAST + "\"}");
        assertThat(result).hasStatus(202);
        assertThat(result.getResponse().getHeader("Location")).isNull();
        assertStateless(result, "compra");
    }

    private MvcTestResult purchase(String eventId, String contentType, String content) {
        MockMvcRequestBuilder request = mvc.post().uri("/api/partner/events/{id}/purchases", eventId)
                .header(HEADER, KEY).content(content);
        if (contentType != null) {
            request.contentType(contentType);
        }
        return request.exchange();
    }

    private int ticketCount(String eventId) {
        return jdbc.queryForObject("select count(*) from tickets where event_id = ?", Integer.class, eventId);
    }
}
