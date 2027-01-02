package br.com.catraca.sales;

import static br.com.catraca.sales.SalesTestData.APPROVE_FAST;
import static br.com.catraca.sales.SalesTestData.APPROVE_SLOW;
import static br.com.catraca.sales.SalesTestData.DECLINE_FAST;
import static br.com.catraca.sales.SalesTestData.DECLINE_SLOW;
import static br.com.catraca.sales.SalesTestData.OTHER_FINAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventData;
import br.com.catraca.events.EventService;
import br.com.catraca.events.EventValidationException;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Fluxos de ponta a ponta nos gates, pela camada web com o Spring Security da F01, o EventService da
 * F02 e o worker agendado real (relógio ajustável): CX-02, CX-03, CX-04 e as respostas do gateway.
 */
class SalesFlowIntegrationTest extends IntegrationTestBase {

    private static final Pattern PURCHASE_LOCATION = Pattern.compile("^/meus-ingressos\\?compra=(tkt_[a-z0-9]{8})$");
    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    EventService eventService;
    @Autowired
    GatewayProperties gateway;

    private SalesTestData data;
    private CurrentUser organizer;

    @BeforeEach
    void setUp() {
        data = new SalesTestData(jdbc);
        organizer = testUsers.organizerA();
    }

    /** CX-02: conta criada pelo cadastro, sem login automático; depois do login compra e vê o ingresso. */
    @Test
    void signedUpParticipantBuys() {
        Event event = publish(new EventData("Jazz no Porão", in(Duration.ofDays(20)), "Bar X", 2, 10000));
        BrowserSession browser = newBrowser();
        browser.get("/cadastro");

        MvcTestResult signUp = browser.post("/cadastro", "name=Ana Compradora", "email=Ana.Fluxo@Exemplo.com",
                "password=segredo123");
        assertThat(signUp).hasStatus(302);
        assertThat(signUp.getResponse().getHeader("Location")).isEqualTo("/entrar?cadastrado");
        // Sem login automático: comprar ainda leva ao login.
        MvcTestResult anonymous = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=" + APPROVE_FAST);
        assertThat(anonymous).hasStatus(302);
        assertThat(anonymous.getResponse().getHeader("Location")).endsWith("/entrar");
        assertThat(data.tickets()).isZero();

        assertThat(browser.login("ana.fluxo@exemplo.com", "segredo123")).hasStatus(302);
        assertThat(body(browser.get("/eventos/" + event.getId()))).contains("data-role=\"purchase-form\"");
        String ticketId = purchase(browser, event, APPROVE_FAST);

        String myTickets = body(browser.get("/meus-ingressos?compra=" + ticketId));
        assertThat(myTickets).contains("data-role=\"purchase-notice\"")
                .contains("<tr data-ticket-id=\"" + ticketId + "\" data-event-id=\"" + event.getId() + "\">")
                .contains("<td data-col=\"event\">Jazz no Porão</td>")
                .contains("<td data-col=\"status\">pendente</td>")
                .contains("<td data-col=\"price\">R$ 100,00</td>");
        Map<String, Object> row = data.ticketRow(ticketId);
        assertThat(row).containsEntry("buyer_email", "ana.fluxo@exemplo.com").containsEntry("channel", "STOREFRONT");
        assertThat(jdbc.queryForObject("select u.email from users u join tickets t on t.participant_id = u.id "
                + "where t.id = ?", String.class, ticketId)).isEqualTo("ana.fluxo@exemplo.com");
    }

    /** CX-03: rascunho fora da vitrine; publicado aparece com vagas = lotação. */
    @Test
    void draftHiddenThenPublishedShowsCapacity() {
        Event draft = eventService.create(organizer.id(),
                new EventData("Rascunho do fluxo", in(Duration.ofDays(15)), "Teatro", 7, 4550));
        BrowserSession visitor = newBrowser();

        assertThat(body(visitor.get("/"))).doesNotContain(draft.getId()).doesNotContain("Rascunho do fluxo");
        assertThat(visitor.get("/eventos/" + draft.getId())).hasStatus(404);

        eventService.publish(organizer.id(), draft.getId());

        String list = body(visitor.get("/"));
        assertThat(list).contains("<li data-event-id=\"" + draft.getId() + "\">")
                .contains("data-col=\"name\">Rascunho do fluxo</a>")
                .contains("<span data-col=\"price\">R$ 45,50</span>")
                .contains("<span data-col=\"available-seats\">7</span>");
        MvcTestResult page = visitor.get("/eventos/" + draft.getId());
        assertThat(page).hasStatusOk();
        assertThat(body(page)).contains("<span data-col=\"available-seats\">7</span>")
                .contains("data-role=\"purchase-form\"");
    }

    /** CX-04: lotação não cai abaixo das ocupadas, pode subir; preço novo só nas compras seguintes. */
    @Test
    void capacityAndPriceRules() {
        Instant startsAt = in(Duration.ofDays(12));
        Event event = publish(new EventData("Regras", startsAt, "Bar", 3, 10000));
        BrowserSession buyer = loggedIn(testUsers.participant());
        String first = purchase(buyer, event, APPROVE_FAST);
        String second = purchase(buyer, event, APPROVE_SLOW);
        assertThat(seats(buyer, event)).isEqualTo("1");

        assertThatThrownBy(() -> eventService.update(organizer.id(), event.getId(),
                new EventData("Regras", startsAt, "Bar", 1, 10000))).isInstanceOf(EventValidationException.class);
        assertThat(seats(buyer, event)).isEqualTo("1");

        eventService.update(organizer.id(), event.getId(), new EventData("Regras", startsAt, "Bar", 2, 10000));
        assertThat(seats(buyer, event)).isEqualTo("0");
        assertThat(body(buyer.get("/eventos/" + event.getId())))
                .contains("<p data-role=\"sold-out\">Ingressos esgotados</p>");
        assertThat(buyer.post("/eventos/" + event.getId() + "/comprar", "cardNumber=" + APPROVE_FAST)).hasStatus(409);

        eventService.update(organizer.id(), event.getId(), new EventData("Regras", startsAt, "Bar", 4, 15000));
        assertThat(seats(buyer, event)).isEqualTo("2");
        String third = purchase(buyer, event, APPROVE_FAST);

        String myTickets = body(buyer.get("/meus-ingressos"));
        assertThat(price(myTickets, first)).isEqualTo("R$ 100,00");
        assertThat(price(myTickets, second)).isEqualTo("R$ 100,00");
        assertThat(price(myTickets, third)).isEqualTo("R$ 150,00");
        assertThat(data.ticketRow(first)).containsEntry("price_cents", 10000L);
        assertThat(data.ticketRow(third)).containsEntry("price_cents", 15000L);
    }

    /**
     * Respostas do gateway pelo worker agendado real: com o relógio parado nada muda; avançado além do
     * atraso rápido (escalado), 0001 confirma e 0002/9999 recusam liberando vaga, e os lentos seguem
     * pendentes até o relógio passar do atraso longo.
     */
    @Test
    void gatewayFlows() throws InterruptedException {
        assertThat(gateway.delayScale()).as("gates rodam com atraso reduzido, mas não zero").isPositive();
        Event event = publish(new EventData("Gateway", in(Duration.ofDays(9)), "Bar", 5, 10000));
        BrowserSession buyer = loggedIn(testUsers.participant());
        Map<String, String> tickets = new LinkedHashMap<>();
        for (String card : new String[] {APPROVE_FAST, DECLINE_FAST, OTHER_FINAL, APPROVE_SLOW, DECLINE_SLOW}) {
            tickets.put(card, purchase(buyer, event, card));
        }
        assertThat(seats(buyer, event)).isEqualTo("0");

        Thread.sleep(600); // 3 ciclos do worker com o relógio parado: nada vence
        assertThat(tickets.values()).allSatisfy(id -> assertThat(data.status(id)).isEqualTo(TicketStatus.PENDING));

        clock.advance(SalesTestData.scaled(4000, gateway.delayScale()).plusMillis(1));
        waitUntil(() -> data.processed(tickets.get(APPROVE_FAST)) && data.processed(tickets.get(DECLINE_FAST))
                && data.processed(tickets.get(OTHER_FINAL)));
        assertThat(data.status(tickets.get(APPROVE_FAST))).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(tickets.get(DECLINE_FAST))).isEqualTo(TicketStatus.DECLINED);
        assertThat(data.status(tickets.get(OTHER_FINAL))).isEqualTo(TicketStatus.DECLINED);
        assertThat(data.status(tickets.get(APPROVE_SLOW))).isEqualTo(TicketStatus.PENDING);
        assertThat(data.status(tickets.get(DECLINE_SLOW))).isEqualTo(TicketStatus.PENDING);
        assertThat(seats(buyer, event)).isEqualTo("2");

        String myTickets = body(buyer.get("/meus-ingressos"));
        assertThat(status(myTickets, tickets.get(APPROVE_FAST))).isEqualTo("confirmado");
        assertThat(status(myTickets, tickets.get(DECLINE_FAST))).isEqualTo("recusado");
        assertThat(status(myTickets, tickets.get(APPROVE_SLOW))).isEqualTo("pendente");

        clock.advance(SalesTestData.scaled(38000, gateway.delayScale()));
        waitUntil(() -> data.processed(tickets.get(APPROVE_SLOW)) && data.processed(tickets.get(DECLINE_SLOW)));
        assertThat(data.status(tickets.get(APPROVE_SLOW))).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(tickets.get(DECLINE_SLOW))).isEqualTo(TicketStatus.DECLINED);
        assertThat(seats(buyer, event)).isEqualTo("3");
        myTickets = body(buyer.get("/meus-ingressos"));
        assertThat(status(myTickets, tickets.get(APPROVE_SLOW))).isEqualTo("confirmado");
        assertThat(status(myTickets, tickets.get(DECLINE_SLOW))).isEqualTo("recusado");
    }

    // ---------------------------------------------------------------- apoio

    private Instant in(Duration duration) {
        return clock.instant().plus(duration);
    }

    private Event publish(EventData eventData) {
        Event event = eventService.create(organizer.id(), eventData);
        return eventService.publish(organizer.id(), event.getId());
    }

    private BrowserSession loggedIn(CurrentUser user) {
        BrowserSession browser = newBrowser();
        assertThat(browser.loginAs(user)).hasStatus(302);
        return browser;
    }

    private static String purchase(BrowserSession browser, Event event, String card) {
        MvcTestResult result = browser.post("/eventos/" + event.getId() + "/comprar", "cardNumber=" + card);
        assertThat(result).hasStatus(302);
        Matcher matcher = PURCHASE_LOCATION.matcher(result.getResponse().getHeader("Location"));
        assertThat(matcher.matches()).isTrue();
        return matcher.group(1);
    }

    private static String seats(BrowserSession browser, Event event) {
        return capture(body(browser.get("/eventos/" + event.getId())),
                "<span data-col=\"available-seats\">([0-9]+)</span>");
    }

    private static String price(String myTickets, String ticketId) {
        return rowCol(myTickets, ticketId, "price");
    }

    private static String status(String myTickets, String ticketId) {
        return rowCol(myTickets, ticketId, "status");
    }

    private static String rowCol(String myTickets, String ticketId, String col) {
        String row = capture(myTickets, "(?s)<tr data-ticket-id=\"" + ticketId + "\"[^>]*>(.*?)</tr>");
        return capture(row, "<td data-col=\"" + col + "\">([^<]*)</td>");
    }

    private static String capture(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as("padrão %s", regex).isTrue();
        return matcher.group(1);
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + POLL_TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condição não ficou verdadeira em " + POLL_TIMEOUT);
            }
            Thread.sleep(50);
        }
    }
}
