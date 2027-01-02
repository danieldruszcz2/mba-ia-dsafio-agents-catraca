package br.com.catraca.sales.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Role;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Compra pela vitrine (POST /eventos/{id}/comprar) com o Spring Security da F01 ativo: 302 para Meus
 * ingressos sem esperar o gateway (R06), 422/404/409, visitante levado ao login sem compra repetida
 * depois (CX-02, D3), organizador e POST sem CSRF com 403 (D4).
 */
@ExtendWith(OutputCaptureExtension.class)
class StorefrontPurchaseIntegrationTest extends IntegrationTestBase {

    private static final Pattern PURCHASE_LOCATION = Pattern.compile("^/meus-ingressos\\?compra=(tkt_[a-z0-9]{8})$");
    private static final String INVALID_CARD_MESSAGE =
            "<p data-role=\"purchase-error\">Informe os 16 dígitos do número do cartão, sem espaços.</p>";

    private CurrentUser organizer;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
    }

    @Test
    void respondsWithoutWaitingGateway() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        BrowserSession browser = loggedIn(participant);

        MvcTestResult result = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000003");

        assertThat(result).hasStatus(302);
        String ticketId = ticketIdFrom(result);
        // Relógio parado: o gateway ainda não respondeu e a compra já foi respondida.
        assertThat(status(ticketId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select due_at from payment_jobs where ticket_id = ?", Timestamp.class,
                ticketId).toInstant()).isAfter(clock.instant());
        assertThat(jdbc.queryForObject("select count(*) from tickets where event_id = ? and status = 'PENDING'",
                Integer.class, event.getId())).isEqualTo(1);

        String myTickets = body(browser.get("/meus-ingressos?compra=" + ticketId));
        assertThat(myTickets).contains("<p data-role=\"purchase-notice\">Compra recebida! O ingresso fica pendente "
                + "até a resposta do pagamento.</p>").contains("data-ticket-id=\"" + ticketId + "\"");
        assertThat(body(browser.get("/eventos/" + event.getId())))
                .contains("<span data-col=\"available-seats\">2</span>");
    }

    @Test
    void buyerEmailIsAccountEmail() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 12345);
        CurrentUser buyer = testUsers.create("Bia", "Bia.Compradora@Exemplo.COM", "segredo123",
                Role.PARTICIPANT);
        BrowserSession browser = newBrowser();
        assertThat(browser.login("bia.compradora@exemplo.com", "segredo123")).hasStatus(302);

        String ticketId = ticketIdFrom(browser.post("/eventos/" + event.getId() + "/comprar",
                "cardNumber=4000000000000001"));

        Map<String, Object> row = jdbc.queryForMap("select * from tickets where id = ?", ticketId);
        assertThat(row).containsEntry("buyer_email", "bia.compradora@exemplo.com")
                .containsEntry("participant_id", buyer.id()).containsEntry("channel", "STOREFRONT")
                .containsEntry("card_last4", "0001").containsEntry("price_cents", 12345L)
                .containsEntry("status", "PENDING");
    }

    @Test
    void invalidCardShows422() {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        BrowserSession browser = loggedIn(participant);

        for (String card : Arrays.asList("400000000000001", "40000000000000011", "400000000000000A",
                "4000 0000 0000 0001", "4000-0000-0000-0001", "")) {
            MvcTestResult result = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=" + card);
            assertThat(result).as("[%s]", card).hasStatus(422);
            String body = body(result);
            assertThat(body).as("[%s]", card).contains(INVALID_CARD_MESSAGE)
                    .contains("<h1 data-col=\"name\">Evento de teste</h1>")
                    .contains("<span data-col=\"available-seats\">1</span>")
                    .contains("data-role=\"purchase-form\"")
                    .doesNotContain("data-role=\"sold-out\"");
            if (!card.isEmpty()) {
                assertThat(body).as("o cartão digitado não volta na página").doesNotContain("value=\"" + card);
            }
        }
        // Sem o campo: também 422.
        assertThat(browser.post("/eventos/" + event.getId() + "/comprar")).hasStatus(422);
        assertThat(tickets()).isZero();
    }

    @Test
    void invalidAccountEmailGivesGenericMessage(CapturedOutput output) {
        // Conta gravada fora do cadastro (que valida o e-mail): a compra recusa sem culpar o cartão.
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        CurrentUser broken = testUsers.create("Sem arroba", "sem-arroba", "segredo123", Role.PARTICIPANT);
        BrowserSession browser = newBrowser();
        assertThat(browser.login("sem-arroba", "segredo123")).hasStatus(302);

        MvcTestResult valid = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001");
        assertThat(valid).hasStatus(422);
        assertThat(body(valid)).contains("<p data-role=\"purchase-error\">Não foi possível concluir a compra.</p>")
                .doesNotContain("Informe os 16 dígitos");
        assertThat(output.getOut()).contains("e-mail da conta " + broken.id() + " não passou na validação");

        MvcTestResult both = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=123");
        assertThat(both).hasStatus(422);
        assertThat(body(both)).contains(INVALID_CARD_MESSAGE);
        assertThat(tickets()).isZero();
    }

    @Test
    void invalidCardComesBeforeAvailabilityAndSeats() {
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        Event soldOut = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(soldOut.getId(), TicketStatus.CONFIRMED);
        BrowserSession browser = loggedIn(participant);

        MvcTestResult onCancelled = browser.post("/eventos/" + cancelled.getId() + "/comprar", "cardNumber=123");
        assertThat(onCancelled).hasStatus(422);
        assertThat(body(onCancelled)).contains(INVALID_CARD_MESSAGE).contains("Evento não encontrado.")
                .doesNotContain("Evento de teste").doesNotContain("data-col=");

        MvcTestResult onSoldOut = browser.post("/eventos/" + soldOut.getId() + "/comprar",
                "cardNumber=400000000000001");
        assertThat(onSoldOut).hasStatus(422);
        assertThat(body(onSoldOut)).contains(INVALID_CARD_MESSAGE).contains("<p data-role=\"sold-out\">");

        assertThat(browser.post("/eventos/evt_naoexis/comprar", "cardNumber=1")).hasStatus(422);
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void soldOutAttemptShowsMessage() {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        BrowserSession first = loggedIn(participant);
        BrowserSession second = loggedIn(testUsers.newParticipant());
        assertThat(body(second.get("/eventos/" + event.getId()))).contains("data-role=\"purchase-form\"");

        assertThat(first.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001"))
                .hasStatus(302);
        MvcTestResult attempt = second.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001");

        assertThat(attempt).hasStatus(409);
        assertThat(body(attempt)).contains("<p data-role=\"sold-out\">Ingressos esgotados</p>")
                .contains("<span data-col=\"available-seats\">0</span>")
                .contains("<h1 data-col=\"name\">Evento de teste</h1>")
                .doesNotContain("data-role=\"purchase-form\"").doesNotContain("name=\"cardNumber\"");
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void unavailableEventIs404() {
        Event draft = fixtures.draftEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        BrowserSession browser = loggedIn(participant);

        for (String id : List.of(draft.getId(), cancelled.getId(), "evt_naoexis")) {
            MvcTestResult result = browser.post("/eventos/" + id + "/comprar", "cardNumber=4000000000000001");
            assertThat(result).as(id).hasStatus(404);
            assertThat(body(result)).as(id).contains("<h1 data-role=\"unavailable\">Evento não encontrado.</h1>")
                    .doesNotContain("Evento de teste").doesNotContain("data-col=");
        }
        assertThat(tickets()).isZero();
    }

    @Test
    void visitorRedirectedToLogin() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        BrowserSession visitor = newBrowser();
        assertThat(body(visitor.get("/eventos/" + event.getId()))).contains("data-role=\"purchase-form\"");

        MvcTestResult result = visitor.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001");

        assertThat(result).hasStatus(302);
        assertThat(URI.create(result.getResponse().getHeader("Location")).getPath()).isEqualTo("/entrar");
        assertThat(tickets()).isZero();
    }

    @Test
    void visitorPurchaseIsNotReplayedAfterLogin() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        BrowserSession visitor = newBrowser();
        visitor.get("/eventos/" + event.getId());
        assertThat(visitor.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001"))
                .hasStatus(302);

        MvcTestResult login = visitor.loginAs(participant);

        assertThat(login).hasStatus(302);
        assertThat(login.getResponse().getHeader("Location")).isEqualTo("/");
        assertThat(tickets()).isZero();
        assertThat(body(visitor.get("/meus-ingressos"))).contains("Você ainda não tem ingressos.");
    }

    @Test
    void organizerGets403() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        for (CurrentUser user : List.of(organizer, testUsers.organizerB())) {
            BrowserSession browser = loggedIn(user);
            assertThat(browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001"))
                    .hasStatus(403);
        }
        assertThat(tickets()).isZero();
    }

    @Test
    void missingCsrfIsRejected() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        BrowserSession browser = loggedIn(participant);

        assertThat(browser.postWithoutCsrf("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001"))
                .hasStatus(403);
        assertThat(tickets()).isZero();
    }

    @Test
    void participantCanBuyAgainUntilSoldOut() {
        Event event = fixtures.publishedEvent(organizer.id(), 2, 10000);
        BrowserSession browser = loggedIn(participant);
        String first = ticketIdFrom(browser.post("/eventos/" + event.getId() + "/comprar",
                "cardNumber=4000000000000001"));
        String second = ticketIdFrom(browser.post("/eventos/" + event.getId() + "/comprar",
                "cardNumber=4000000000000002"));
        assertThat(first).isNotEqualTo(second);
        assertThat(browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=4000000000000001"))
                .hasStatus(409);
        assertThat(body(browser.get("/eventos/" + event.getId())))
                .contains("<p data-role=\"sold-out\">Ingressos esgotados</p>");
    }

    // ---------------------------------------------------------------- apoio

    private BrowserSession loggedIn(CurrentUser user) {
        BrowserSession browser = newBrowser();
        assertThat(browser.loginAs(user)).hasStatus(302);
        return browser;
    }

    private static String ticketIdFrom(MvcTestResult result) {
        assertThat(result).hasStatus(302);
        String location = result.getResponse().getHeader("Location");
        Matcher matcher = PURCHASE_LOCATION.matcher(location);
        assertThat(matcher.matches()).as("Location %s", location).isTrue();
        return matcher.group(1);
    }

    private String status(String ticketId) {
        return jdbc.queryForObject("select status from tickets where id = ?", String.class, ticketId);
    }

    private int tickets() {
        return jdbc.queryForObject("select count(*) from tickets", Integer.class);
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
