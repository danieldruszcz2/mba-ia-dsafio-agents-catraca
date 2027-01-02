package br.com.catraca.sales.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.io.UnsupportedEncodingException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Vitrine pública (F03.P3, CA-F03-01, CA-F03-06, D1, D3, D4) com o Spring Security da F01 ativo:
 * só eventos à venda, na ordem do catálogo, com vagas = lotação − (pendentes + confirmados).
 */
class StorefrontPagesIntegrationTest extends IntegrationTestBase {

    private static final Pattern ITEM = Pattern.compile("<li data-event-id=\"(evt_[a-z0-9]{8})\">(.*?)</li>",
            Pattern.DOTALL);

    private CurrentUser organizer;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
    }

    // ---------------------------------------------------------------- GET /

    @Test
    void vitrineVaziaSemLogin() {
        MvcTestResult result = mvc.get().uri("/").exchange();
        assertThat(result).hasStatusOk();
        assertThat(body(result)).contains("<title>Vitrine · Catraca</title>")
                .contains("<p data-role=\"empty\">Nenhum evento à venda no momento.</p>")
                .doesNotContain("data-event-id=");
    }

    @Test
    void soEventosAVendaNaOrdemDoCatalogoComVagas() {
        Instant now = clock.instant();
        clock.setInstant(now.plus(Duration.ofDays(2)));
        Event later = fixtures.publishedEvent(organizer.id(), 4, 10000);          // starts = now + 32 dias
        clock.setInstant(now);
        Event sooner = fixtures.publishedEvent(testUsers.organizerB().id(), 5, 12345); // now + 30 dias
        Event draft = fixtures.draftEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        fixtures.ticket(later.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(later.getId(), TicketStatus.PENDING);
        fixtures.ticket(later.getId(), TicketStatus.DECLINED);   // não ocupa vaga
        fixtures.ticket(later.getId(), TicketStatus.CANCELLED);  // não ocupa vaga

        String body = body(mvc.get().uri("/").exchange());

        assertThat(itemIds(body)).containsExactly(sooner.getId(), later.getId());
        assertThat(body).doesNotContain(draft.getId()).doesNotContain(cancelled.getId())
                .doesNotContain("data-role=\"empty\"");
        assertThat(item(body, sooner.getId()))
                .contains("<a href=\"/eventos/" + sooner.getId() + "\" data-col=\"name\">Evento de teste</a>")
                .contains("<span data-col=\"starts-at\">29/01/2027 12:00</span>")
                .contains("<span data-col=\"venue\">Local de teste</span>")
                .contains("<span data-col=\"price\">R$ 123,45</span>")
                .contains("<span>Vagas disponíveis: <span data-col=\"available-seats\">5</span></span>")
                .doesNotContain("data-role=\"sold-out\"");
        assertThat(item(body, later.getId()))
                .contains("<span data-col=\"available-seats\">2</span>")
                .contains("<span data-col=\"starts-at\">31/01/2027 12:00</span>")
                .contains("<span data-col=\"price\">R$ 100,00</span>");
    }

    @Test
    void esgotadoContinuaNaVitrineComAMensagem() {
        Event event = fixtures.publishedEvent(organizer.id(), 2, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);

        String item = item(body(mvc.get().uri("/").exchange()), event.getId());

        assertThat(item).contains("<span data-col=\"available-seats\">0</span>")
                .contains("<strong data-role=\"sold-out\">Ingressos esgotados</strong>");
    }

    @Test
    void vitrineParaQualquerPapel() {
        Event event = fixtures.publishedEvent(organizer.id());
        for (CurrentUser user : List.of(participant, organizer)) {
            MvcTestResult result = mvc.get().uri("/").with(testUsers.as(user)).exchange();
            assertThat(result).as(user.role().name()).hasStatusOk();
            assertThat(itemIds(body(result))).containsExactly(event.getId());
        }
    }

    @Test
    void nomeELocalSaoEscapados() {
        Event event = fixtures.publishedEvent(organizer.id());
        jdbc.update("update events set name = '<b>Show & cia</b>', venue = '\"Bar\" <i>' where id = ?",
                event.getId());
        String body = body(mvc.get().uri("/").exchange());
        assertThat(body).contains("&lt;b&gt;Show &amp; cia&lt;/b&gt;").contains("&quot;Bar&quot; &lt;i&gt;")
                .doesNotContain("<b>Show");
        assertThat(body(mvc.get().uri("/eventos/" + event.getId()).exchange()))
                .contains("&lt;b&gt;Show &amp; cia&lt;/b&gt;").doesNotContain("<b>Show");
    }

    // ---------------------------------------------------------------- GET /eventos/{id}

    @Test
    void paginaDoEventoParaVisitanteComFormulario() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);

        MvcTestResult result = mvc.get().uri("/eventos/" + event.getId()).exchange();

        assertThat(result).hasStatusOk();
        String body = body(result);
        assertThat(body).contains("<title>Evento de teste · Catraca</title>")
                .contains("<section data-event-id=\"" + event.getId() + "\">")
                .contains("<h1 data-col=\"name\">Evento de teste</h1>")
                .contains("<span data-col=\"starts-at\">29/01/2027 12:00</span>")
                .contains("<span data-col=\"venue\">Local de teste</span>")
                .contains("<span data-col=\"price\">R$ 100,00</span>")
                .contains("<span>Vagas disponíveis: <span data-col=\"available-seats\">2</span></span>")
                .contains("<form data-role=\"purchase-form\" method=\"post\" action=\"/eventos/" + event.getId()
                        + "/comprar\">")
                .contains("name=\"_csrf\"")
                .contains("<label>Número do cartão <input name=\"cardNumber\" inputmode=\"numeric\" maxlength=\"16\" "
                        + "required></label>")
                .contains("<button type=\"submit\">Comprar ingresso</button>")
                .doesNotContain("data-role=\"sold-out\"")
                .doesNotContain("data-role=\"organizer-notice\"")
                .doesNotContain("data-role=\"purchase-error\"");
        assertThat(count(body, "data-role=\"purchase-form\"")).isEqualTo(1);
    }

    @Test
    void participanteVeOFormularioSemAviso() {
        Event event = fixtures.publishedEvent(organizer.id());
        String body = body(mvc.get().uri("/eventos/" + event.getId()).with(testUsers.as(participant)).exchange());
        assertThat(body).contains("data-role=\"purchase-form\"").contains("name=\"cardNumber\"")
                .doesNotContain("data-role=\"organizer-notice\"");
    }

    @Test
    void organizerSeesNoticeWithoutForm() {
        Event event = fixtures.publishedEvent(testUsers.organizerB().id());
        for (CurrentUser user : List.of(organizer, testUsers.organizerB())) {
            MvcTestResult result = mvc.get().uri("/eventos/" + event.getId()).with(testUsers.as(user)).exchange();
            assertThat(result).hasStatusOk();
            assertThat(body(result)).contains("<h1 data-col=\"name\">Evento de teste</h1>")
                    .contains("<p data-role=\"organizer-notice\">Compras são feitas com uma conta de participante.</p>")
                    .doesNotContain("data-role=\"purchase-form\"").doesNotContain("name=\"cardNumber\"")
                    .doesNotContain("data-role=\"sold-out\"");
        }
    }

    @Test
    void organizadorEmEventoEsgotadoVeAsDuasMensagens() {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        String body = body(mvc.get().uri("/eventos/" + event.getId()).with(testUsers.as(organizer)).exchange());
        assertThat(body).contains("<p data-role=\"sold-out\">Ingressos esgotados</p>")
                .contains("data-role=\"organizer-notice\"").doesNotContain("data-role=\"purchase-form\"");
    }

    @Test
    void soldOutReplacesForm() {
        Event event = fixtures.publishedEvent(organizer.id(), 2, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);

        for (MvcTestResult result : List.of(mvc.get().uri("/eventos/" + event.getId()).exchange(),
                mvc.get().uri("/eventos/" + event.getId()).with(testUsers.as(participant)).exchange())) {
            assertThat(result).hasStatusOk();
            assertThat(body(result)).contains("<span data-col=\"available-seats\">0</span>")
                    .contains("<p data-role=\"sold-out\">Ingressos esgotados</p>")
                    .doesNotContain("data-role=\"purchase-form\"").doesNotContain("name=\"cardNumber\"");
        }
    }

    @Test
    void rascunhoCanceladoEInexistenteDao404SemDados() {
        Event draft = fixtures.draftEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        jdbc.update("update events set name = 'Rascunho secreto' where id = ?", draft.getId());

        for (String id : List.of(draft.getId(), cancelled.getId(), "evt_naoexis", "qualquer-coisa")) {
            for (MvcTestResult result : List.of(mvc.get().uri("/eventos/" + id).exchange(),
                    mvc.get().uri("/eventos/" + id).with(testUsers.as(participant)).exchange(),
                    mvc.get().uri("/eventos/" + id).with(testUsers.as(organizer)).exchange())) {
                assertThat(result).as(id).hasStatus(404);
                assertThat(body(result)).as(id).contains("<title>Evento não encontrado · Catraca</title>")
                        .contains("<h1 data-role=\"unavailable\">Evento não encontrado.</h1>")
                        .doesNotContain("Rascunho secreto").doesNotContain("Evento de teste")
                        .doesNotContain("Local de teste").doesNotContain("data-col=")
                        .doesNotContain("data-role=\"purchase-form\"");
            }
        }
    }

    // ---------------------------------------------------------------- apoio

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> itemIds(String body) {
        List<String> ids = new ArrayList<>();
        Matcher matcher = ITEM.matcher(body);
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    private static String item(String body, String eventId) {
        Matcher matcher = ITEM.matcher(body);
        while (matcher.find()) {
            if (matcher.group(1).equals(eventId)) {
                return matcher.group(2);
            }
        }
        throw new AssertionError("item do evento " + eventId + " ausente da vitrine");
    }

    private static int count(String body, String text) {
        return body.split(Pattern.quote(text), -1).length - 1;
    }
}
