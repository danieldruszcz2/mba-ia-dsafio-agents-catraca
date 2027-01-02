package br.com.catraca.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PaymentWorker;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * CX-10 e CX-11 de ponta a ponta pelas rotas HTTP reais da F02 e da F03 (BrowserSession, Spring
 * Security da F01), com o painel lido no HTML da página de gestão pelos ids da spec. Pagamentos
 * resolvidos por PaymentWorker.processDueJobs(Instant) com o relógio parado.
 */
class DashboardFlowIntegrationTest extends IntegrationTestBase {

    private static final String FUTURO = "2030-12-05T21:00";
    private static final String APPROVE_FAST = "4000000000000001";
    private static final String DECLINE_FAST = "4000000000000002";
    private static final String APPROVE_SLOW = "4000000000000003";
    private static final Pattern EVENT_LOCATION = Pattern.compile("^/organizador/eventos/(evt_[a-z0-9]{8})$");
    private static final Pattern PURCHASE_LOCATION = Pattern.compile("^/meus-ingressos\\?compra=(tkt_[a-z0-9]{8})$");
    private static final String SECTION_OPEN = "<section class=\"secao-gestao\" id=\"secao-painel\">";

    @Autowired
    PaymentWorker worker;

    private BrowserSession organizer;
    private BrowserSession buyer;

    @BeforeEach
    void setUp() {
        organizer = loggedIn(testUsers.organizerA());
        buyer = loggedIn(testUsers.participant());
    }

    /**
     * CX-11: lotação 2 a R$ 100,00; uma confirmada, uma recusada, outra confirmada; preço R$ 150,00 e
     * lotação 3; mais uma confirmada → 3, 0, 0, 0, R$ 350,00, 0. Com um cartão lento em andamento,
     * Pendentes conta 1 e a receita não muda.
     */
    @Test
    void cx11RevenueWithCurrentPrice() {
        String event = createAndPublish("Painel CX11", 2, "100,00");

        String first = purchase(event, APPROVE_FAST);
        String declined = purchase(event, DECLINE_FAST);
        resolvePayments();
        assertThat(status(first)).isEqualTo("CONFIRMED");
        assertThat(status(declined)).isEqualTo("DECLINED");
        assertThat(panel(event)).containsExactly("1", "0", "0", "1", "R$ 100,00", "0");

        purchase(event, APPROVE_FAST);
        resolvePayments();
        assertThat(panel(event)).containsExactly("2", "0", "0", "0", "R$ 200,00", "0");

        edit(event, "Painel CX11", 3, "150,00");
        assertThat(panel(event)).as("mudar o preço não altera a receita já contada")
                .containsExactly("2", "0", "0", "1", "R$ 200,00", "0");

        purchase(event, APPROVE_FAST);
        resolvePayments();
        assertThat(panel(event)).containsExactly("3", "0", "0", "0", "R$ 350,00", "0");
        assertThat(value(managementPage(event), "evento-preco")).isEqualTo("R$ 150,00");
        assertThat(jdbc.queryForList("""
                select status || '|' || price_cents || '|' || count(*) from tickets where event_id = ?
                group by status, price_cents order by status, price_cents""", String.class, event))
                .containsExactly("CONFIRMED|10000|2", "CONFIRMED|15000|1", "DECLINED|10000|1");

        // Cartão lento em andamento: o relógio parado segura a resposta (31–38 s no modo padrão).
        edit(event, "Painel CX11", 4, "150,00");
        String slow = purchase(event, APPROVE_SLOW);
        assertThat(status(slow)).isEqualTo("PENDING");
        assertThat(panel(event)).as("o pendente ocupa a vaga e não entra na receita")
                .containsExactly("3", "1", "0", "0", "R$ 350,00", "0");
    }

    /**
     * CX-10: as vagas do painel batem com o resumo da página de gestão (evento-vagas-disponiveis) e com a
     * vitrine (available-seats), antes e depois do cancelamento, quando o painel mostra 0.
     */
    @Test
    void cx10SeatsMatchEverywhere() {
        String event = createAndPublish("Painel vagas", 3, "20,00");
        assertSeats(event, "3");

        String confirmed = purchase(event, APPROVE_FAST);
        resolvePayments();
        String pending = purchase(event, APPROVE_SLOW);
        assertSeats(event, "1");
        assertThat(panel(event)).containsExactly("1", "1", "0", "1", "R$ 20,00", "0");

        // Cancelamento pelos caminhos que os triggers aceitam (como a F07 fará).
        fixtures.cancel(event);
        fixtures.refund(confirmed);
        assertThat(jdbc.update("update tickets set status = 'CANCELLED' where id = ? and status = 'PENDING'",
                pending)).isEqualTo(1);

        String page = managementPage(event);
        assertThat(panelOf(page)).containsExactly("0", "0", "0", "0", "R$ 0,00", "1");
        assertThat(value(page, "evento-vagas-disponiveis")).isEqualTo("0");
        assertThat(body(buyer.get("/"))).doesNotContain("data-event-id=\"" + event + "\"");
        assertThat(buyer.get("/eventos/" + event)).hasStatus(404);
    }

    /** CX-10 / CA-F06-04: o organizador B, na URL do evento de A, não vê nenhum número. */
    @Test
    void cx10OtherOrganizerSeesNothing() {
        String event = createAndPublish("Painel de A", 5, "77,70");
        purchase(event, APPROVE_FAST);
        purchase(event, APPROVE_FAST);
        resolvePayments();
        assertThat(panel(event)).containsExactly("2", "0", "0", "3", "R$ 155,40", "0");

        BrowserSession other = loggedIn(testUsers.organizerB());
        MvcTestResult result = other.get("/organizador/eventos/" + event);

        assertThat(result).hasStatus(404);
        assertThat(body(result)).contains("Evento não encontrado.")
                .doesNotContain("secao-painel").doesNotContain("painel-").doesNotContain("<dt>Receita</dt>")
                .doesNotContain("R$ 155,40").doesNotContain("Painel de A").doesNotContain(event);
    }

    // ---------------------------------------------------------------- apoio

    private BrowserSession loggedIn(CurrentUser user) {
        BrowserSession browser = newBrowser();
        assertThat(browser.loginAs(user)).hasStatus(302);
        return browser;
    }

    private String createAndPublish(String name, int capacity, String price) {
        MvcTestResult created = organizer.post("/organizador/eventos", "name=" + name, "startsAt=" + FUTURO,
                "venue=Bar do Painel", "capacity=" + capacity, "price=" + price);
        assertThat(created).hasStatus(302);
        Matcher matcher = EVENT_LOCATION.matcher(created.getResponse().getHeader("Location"));
        assertThat(matcher.matches()).isTrue();
        String event = matcher.group(1);
        assertThat(organizer.post("/organizador/eventos/" + event + "/publicar")).hasStatus(302);
        return event;
    }

    private void edit(String event, String name, int capacity, String price) {
        MvcTestResult result = organizer.post("/organizador/eventos/" + event + "/editar", "name=" + name,
                "startsAt=" + FUTURO, "venue=Bar do Painel", "capacity=" + capacity, "price=" + price);
        assertThat(result).hasStatus(302);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/organizador/eventos/" + event);
    }

    private String purchase(String event, String card) {
        MvcTestResult result = buyer.post("/eventos/" + event + "/comprar", "cardNumber=" + card);
        assertThat(result).hasStatus(302);
        Matcher matcher = PURCHASE_LOCATION.matcher(result.getResponse().getHeader("Location"));
        assertThat(matcher.matches()).isTrue();
        return matcher.group(1);
    }

    /** Aplica as respostas agendadas (1 min à frente; o relógio parado impede o worker agendado). */
    private void resolvePayments() {
        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));
    }

    private String status(String ticketId) {
        return jdbc.queryForObject("select status from tickets where id = ?", String.class, ticketId);
    }

    private String managementPage(String event) {
        MvcTestResult result = organizer.get("/organizador/eventos/" + event);
        assertThat(result).hasStatusOk();
        return body(result);
    }

    /** Os seis valores do painel do evento, na ordem de R12, lidos pelos ids da spec. */
    private List<String> panel(String event) {
        return panelOf(managementPage(event));
    }

    private static List<String> panelOf(String page) {
        int start = page.indexOf(SECTION_OPEN);
        assertThat(start).as("secao-painel").isNotNegative();
        String section = page.substring(start, page.indexOf("</section>", start));
        return List.of(value(section, "painel-confirmados"), value(section, "painel-pendentes"),
                value(section, "painel-checkins"), value(section, "painel-vagas-disponiveis"),
                value(section, "painel-receita"), value(section, "painel-estornados"));
    }

    /** Vagas iguais no painel, no resumo da F02 e na vitrine da F03. */
    private void assertSeats(String event, String expected) {
        String page = managementPage(event);
        assertThat(value(page, "painel-vagas-disponiveis")).as("painel").isEqualTo(expected);
        assertThat(value(page, "evento-vagas-disponiveis")).as("resumo da página de gestão").isEqualTo(expected);
        String storefront = body(buyer.get("/"));
        Matcher item = Pattern.compile("(?s)<li data-event-id=\"" + event + "\">(.*?)</li>").matcher(storefront);
        assertThat(item.find()).as("evento na vitrine").isTrue();
        assertThat(capture(item.group(1), "<span data-col=\"available-seats\">([^<]*)</span>")).as("vitrine")
                .isEqualTo(expected);
    }

    private static String value(String html, String id) {
        return capture(html, "<dd id=\"" + id + "\">([^<]*)</dd>");
    }

    private static String capture(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as("padrão %s", regex).isTrue();
        return matcher.group(1);
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
