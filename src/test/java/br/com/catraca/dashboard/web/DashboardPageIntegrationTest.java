package br.com.catraca.dashboard.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Painel na página de gestão da F02 (GET /organizador/eventos/{id}) com o Spring Security da F01 e
 * sessões reais (BrowserSession): marcação da seção 3 da spec em rascunho, publicado e cancelado, e a
 * guarda de propriedade (CA-F06-04, CX-10).
 */
class DashboardPageIntegrationTest extends IntegrationTestBase {

    static final String SECTION_OPEN = "<section class=\"secao-gestao\" id=\"secao-painel\">";
    static final List<String> LABELS = List.of("Confirmados", "Pendentes", "Check-ins", "Vagas disponíveis",
            "Receita", "Estornados");
    static final List<String> IDS = List.of("painel-confirmados", "painel-pendentes", "painel-checkins",
            "painel-vagas-disponiveis", "painel-receita", "painel-estornados");

    private static final Pattern DT = Pattern.compile("<dt([^>]*)>([^<]*)</dt>");
    private static final Pattern DD = Pattern.compile("<dd([^>]*)>([^<]*)</dd>");

    private CurrentUser a;
    private CurrentUser b;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        a = testUsers.organizerA();
        b = testUsers.organizerB();
        participant = testUsers.participant();
    }

    @Test
    void rascunhoMostraZerosEVagasIgualALotacao() {
        Event draft = fixtures.draftEvent(a.id(), 4, 5000);

        String body = page(loggedIn(a), draft.getId());

        assertPanel(body, "0", "0", "0", "4", "R$ 0,00", "0");
        assertThat(section(body)).contains("<h2>Painel</h2>").contains("<dl id=\"painel-indicadores\">");
        assertThat(body).contains("<dd id=\"evento-vagas-disponiveis\">4</dd>");
    }

    @Test
    void publicadoComIngressosDosDoisCanaisECanceladoComEstornados() {
        Event event = fixtures.publishedEvent(a.id(), 10, 10000);
        String id = event.getId();
        String storefront = fixtures.ticket(id, TicketStatus.CONFIRMED, TicketChannel.STOREFRONT, participant.id(),
                10_000, false).getId();
        String partner = fixtures.ticket(id, TicketStatus.CONFIRMED, TicketChannel.PARTNER_API, null, 125_050, true)
                .getId();
        String pending = fixtures.ticket(id, TicketStatus.PENDING, 10_000).getId();
        fixtures.ticket(id, TicketStatus.DECLINED, TicketChannel.STOREFRONT, participant.id(), 10_000, false);
        fixtures.ticket(id, TicketStatus.CANCELLED, 10_000);
        BrowserSession owner = loggedIn(a);

        String published = page(owner, id);
        assertPanel(published, "2", "1", "1", "7", "R$ 1.350,50", "0");
        assertThat(published).contains("<dd id=\"evento-vagas-disponiveis\">7</dd>");
        assertThat(published.indexOf(SECTION_OPEN)).isGreaterThan(published.indexOf("id=\"evento-acoes\""));

        // Cancelamento como a F07 fará: evento PUBLISHED → CANCELLED, confirmados estornados, pendente cancelado.
        fixtures.cancel(id);
        fixtures.refund(storefront);
        fixtures.refund(partner);
        assertThat(jdbc.update("update tickets set status = 'CANCELLED' where id = ? and status = 'PENDING'",
                pending)).isEqualTo(1);

        String cancelled = page(owner, id);
        assertPanel(cancelled, "0", "0", "0", "0", "R$ 0,00", "2");
        assertThat(cancelled).contains("<dd id=\"evento-status\">cancelado</dd>")
                .contains("<dd id=\"evento-vagas-disponiveis\">0</dd>");
    }

    @Test
    void outroOrganizadorRecebe404SemNenhumNumero() {
        Event event = fixtures.publishedEvent(a.id(), 10, 43_210);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED, 43_210);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED, 43_210);
        fixtures.ticket(event.getId(), TicketStatus.REFUNDED, 43_210);
        assertPanel(page(loggedIn(a), event.getId()), "2", "0", "0", "8", "R$ 864,20", "1");

        MvcTestResult result = loggedIn(b).get("/organizador/eventos/" + event.getId());

        assertThat(result).hasStatus(404);
        assertThat(body(result)).contains("Evento não encontrado.")
                .doesNotContain("secao-painel")
                .doesNotContain("painel-")
                .doesNotContain("<h2>Painel</h2>")
                .doesNotContain("<dt>Receita</dt>")
                .doesNotContain("R$ 864,20")
                .doesNotContain("R$ 432,10")
                .doesNotContain(event.getId());
    }

    @Test
    void idInexistenteResponde404SemPainel() {
        MvcTestResult result = loggedIn(a).get("/organizador/eventos/evt_naoexis0");
        assertThat(result).hasStatus(404);
        assertThat(body(result)).doesNotContain("secao-painel").doesNotContain("painel-");
    }

    @Test
    void participanteRecebe403() {
        Event event = fixtures.publishedEvent(a.id());
        MvcTestResult result = loggedIn(participant).get("/organizador/eventos/" + event.getId());
        assertThat(result).hasStatus(403);
        assertThat(body(result)).doesNotContain("secao-painel").doesNotContain("painel-");
    }

    @Test
    void visitanteVaiParaOLogin() {
        Event event = fixtures.publishedEvent(a.id());
        MvcTestResult result = newBrowser().get("/organizador/eventos/" + event.getId());
        assertThat(result).hasStatus(302);
        assertThat(URI.create(result.getResponse().getHeader("Location")).getPath()).isEqualTo("/entrar");
        assertThat(body(result)).doesNotContain("secao-painel").doesNotContain("painel-");
    }

    // ---------------------------------------------------------------- apoio

    private BrowserSession loggedIn(CurrentUser user) {
        BrowserSession browser = newBrowser();
        assertThat(browser.loginAs(user)).hasStatus(302);
        return browser;
    }

    private static String page(BrowserSession browser, String eventId) {
        MvcTestResult result = browser.get("/organizador/eventos/" + eventId);
        assertThat(result).hasStatusOk();
        return body(result);
    }

    /**
     * Regras da marcação (spec, seção 3): uma seção, título, os seis dt sem atributos na ordem de R12 e
     * os seis dd só com o id, texto direto, com os valores esperados.
     */
    static void assertPanel(String body, String confirmed, String pending, String checkins, String seats,
                            String revenue, String refunded) {
        assertThat(count(body, SECTION_OPEN)).as("uma seção do painel").isEqualTo(1);
        String section = section(body);
        assertThat(section).contains("<h2>Painel</h2>");

        List<String> labels = new ArrayList<>();
        Matcher dt = DT.matcher(section);
        while (dt.find()) {
            assertThat(dt.group(1)).as("atributos do <dt>%s</dt>", dt.group(2)).isEmpty();
            labels.add(dt.group(2));
        }
        assertThat(labels).containsExactlyElementsOf(LABELS);

        Map<String, String> values = new LinkedHashMap<>();
        Matcher dd = DD.matcher(section);
        while (dd.find()) {
            Matcher id = Pattern.compile("^ id=\"([a-z-]+)\"$").matcher(dd.group(1));
            assertThat(id.matches()).as("<dd%s> só com o atributo id", dd.group(1)).isTrue();
            values.put(id.group(1), dd.group(2));
        }
        assertThat(values.keySet()).containsExactlyElementsOf(IDS);
        assertThat(values.values()).containsExactly(confirmed, pending, checkins, seats, revenue, refunded);
        assertThat(values.get("painel-receita")).doesNotContain("\u00A0");
        for (String id : IDS) {
            assertThat(count(body, "id=\"" + id + "\"")).as(id).isEqualTo(1);
        }
    }

    static String section(String body) {
        int start = body.indexOf(SECTION_OPEN);
        assertThat(start).as("secao-painel na página").isNotNegative();
        return body.substring(start, body.indexOf("</section>", start));
    }

    static int count(String body, String text) {
        int count = 0;
        for (int i = body.indexOf(text); i >= 0; i = body.indexOf(text, i + text.length())) {
            count++;
        }
        return count;
    }

    static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
