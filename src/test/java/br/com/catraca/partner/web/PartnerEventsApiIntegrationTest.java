package br.com.catraca.partner.web;

import static br.com.catraca.partner.web.PartnerApiTestSupport.HEADER;
import static br.com.catraca.partner.web.PartnerApiTestSupport.KEY;
import static br.com.catraca.partner.web.PartnerApiTestSupport.array;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertJson;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertStateless;
import static br.com.catraca.partner.web.PartnerApiTestSupport.body;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventData;
import br.com.catraca.events.EventService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.partner.PartnerEventResponse;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * GET /api/partner/events (CA-F04-01, CX-05): só publicados, exatamente os 5 campos do contrato,
 * priceCents em centavos, availableSeats de R05, ordem do catálogo e startsAt no formato de D5.
 */
class PartnerEventsApiIntegrationTest extends IntegrationTestBase {

    private static final String STARTS_AT_FORMAT =
            "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}-03:00$";

    @Autowired
    EventService eventService;

    private CurrentUser organizer;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
    }

    @Test
    void semEventosAVendaRespondeListaVazia() {
        fixtures.draftEvent(organizer.id());
        MvcTestResult result = list();
        assertThat(result).hasStatusOk();
        assertThat(body(result)).isEqualTo("[]");
        assertJson(result, "lista vazia");
        assertStateless(result, "lista vazia");
    }

    @Test
    void soEventosPublicadosRascunhoECanceladoFicamFora() {
        Event draft = fixtures.draftEvent(organizer.id());
        Event published = fixtures.publishedEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 10, 10000);

        List<Map<String, Object>> items = array(list());

        assertThat(items).extracting(item -> item.get("id")).containsExactly(published.getId());
        assertThat(ids(items)).doesNotContain(draft.getId(), cancelled.getId());
    }

    @Test
    void cadaItemTemExatamenteOsCincoCamposComOsTiposCertos() {
        Event event = fixtures.publishedEvent(organizer.id(), 7, 12345);
        fixtures.publishedEvent(organizer.id(), 3, 100);

        MvcTestResult result = list();
        assertThat(result).hasStatusOk();
        assertJson(result, "lista");
        assertStateless(result, "lista");
        List<Map<String, Object>> items = array(result);
        assertThat(items).hasSize(2);
        for (Map<String, Object> item : items) {
            assertThat(item.keySet()).containsExactlyInAnyOrder("id", "name", "startsAt", "priceCents",
                    "availableSeats");
            assertThat(item.get("id")).isInstanceOf(String.class).asString().matches("^evt_[a-z0-9]{8}$");
            assertThat(item.get("name")).isInstanceOf(String.class);
            assertThat(item.get("startsAt")).isInstanceOf(String.class).asString().matches(STARTS_AT_FORMAT);
            assertThat(item.get("priceCents")).isInstanceOf(Number.class);
            assertThat(item.get("availableSeats")).isInstanceOf(Integer.class);
        }
        Map<String, Object> item = item(items, event.getId());
        assertThat(item.get("name")).isEqualTo(event.getName());
        assertThat(((Number) item.get("priceCents")).longValue()).isEqualTo(12345L);
        assertThat(item.get("availableSeats")).isEqualTo(7);
        // fixture: startsAt = relógio de teste (2026-12-30T15:00:00Z) + 30 dias
        assertThat(item.get("startsAt")).isEqualTo("2027-01-29T12:00:00-03:00")
                .isEqualTo(PartnerEventResponse.formatStartsAt(event.getStartsAt()));
    }

    @Test
    void eventoCriadoEPublicadoPeloOrganizadorApareceComPrecoEmCentavosEVagasIgualALotacao() {
        BrowserSession browser = newBrowser();
        browser.loginAs(organizer);
        MvcTestResult created = browser.post("/organizador/eventos", "name=Jazz no Porão", "startsAt=2031-03-10T21:00",
                "venue=Porão", "capacity=6", "price=99,90");
        assertThat(created).hasStatus(302);
        String location = created.getResponse().getHeader("Location");
        String eventId = location.substring(location.lastIndexOf('/') + 1);

        assertThat(ids(array(list()))).as("rascunho fora da lista").doesNotContain(eventId);

        assertThat(browser.post("/organizador/eventos/" + eventId + "/publicar")).hasStatus(302);
        Map<String, Object> item = item(array(list()), eventId);
        assertThat(item.get("name")).isEqualTo("Jazz no Porão");
        assertThat(item.get("startsAt")).isEqualTo("2031-03-10T21:00:00-03:00");
        assertThat(((Number) item.get("priceCents")).longValue()).isEqualTo(9990L);
        assertThat(item.get("availableSeats")).isEqualTo(6);
    }

    @Test
    void vagasDisponiveisContamSoPendentesEConfirmados() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 5000);
        String id = event.getId();
        fixtures.ticket(id, TicketStatus.PENDING);
        fixtures.ticket(id, TicketStatus.PENDING);
        fixtures.ticket(id, TicketStatus.CONFIRMED);
        fixtures.storefrontTicket(id, testUsers.participant().id(), TicketStatus.CONFIRMED);
        fixtures.ticket(id, TicketStatus.DECLINED);
        fixtures.ticket(id, TicketStatus.CANCELLED);
        fixtures.ticket(id, TicketStatus.REFUNDED);
        fixtures.ticket(id, TicketStatus.REFUNDED, TicketChannel.PARTNER_API, null, 5000, true);

        assertThat(item(array(list()), id).get("availableSeats")).isEqualTo(10 - 4);
    }

    @Test
    void eventoEsgotadoContinuaNaListaComZeroVagas() {
        Event soldOut = fixtures.publishedEvent(organizer.id(), 2, 5000);
        fixtures.ticket(soldOut.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(soldOut.getId(), TicketStatus.PENDING);

        assertThat(item(array(list()), soldOut.getId()).get("availableSeats")).isEqualTo(0);
    }

    @Test
    void ordemPorStartsAtEDepoisPorId() {
        Instant later = at("2031-03-10T22:00");
        Instant earlier = at("2031-03-09T19:30");
        Event e1 = publish(eventService.create(organizer.id(), data("Ordem B", later)));
        Event e2 = publish(eventService.create(organizer.id(), data("Ordem A", earlier)));
        Event e3 = publish(eventService.create(organizer.id(), data("Ordem A2", earlier)));
        Event e4 = publish(eventService.create(organizer.id(), data("Ordem C", at("2030-01-01T10:00"))));

        List<String> expected = Stream.of(e1, e2, e3, e4)
                .sorted(Comparator.comparing(Event::getStartsAt).thenComparing(Event::getId))
                .map(Event::getId).toList();
        List<Map<String, Object>> items = array(list());

        assertThat(ids(items)).containsExactlyElementsOf(expected);
        assertThat(ids(items).get(0)).isEqualTo(e4.getId());
        assertThat(ids(items).get(3)).isEqualTo(e1.getId());
        assertThat(item(items, e2.getId()).get("startsAt")).isEqualTo("2031-03-09T19:30:00-03:00");
        assertThat(item(items, e1.getId()).get("startsAt")).isEqualTo("2031-03-10T22:00:00-03:00");
    }

    @Test
    void publicadoComDataPassadaContinuaNaLista() {
        Event event = fixtures.publishedEvent(organizer.id());
        clock.advance(Duration.ofDays(60));

        assertThat(clock.instant()).isAfter(event.getStartsAt());
        assertThat(ids(array(list()))).containsExactly(event.getId());
    }

    @Test
    void pedirHtmlAindaRespondeJson() {
        Event event = fixtures.publishedEvent(organizer.id());
        for (MediaType accept : List.of(MediaType.TEXT_HTML, MediaType.APPLICATION_XML, MediaType.TEXT_PLAIN)) {
            MvcTestResult result = mvc.get().uri("/api/partner/events").header(HEADER, KEY).accept(accept).exchange();
            assertThat(result).as(accept.toString()).hasStatusOk();
            assertJson(result, "Accept " + accept);
            assertThat(ids(array(result))).containsExactly(event.getId());
        }
    }

    private MvcTestResult list() {
        return mvc.get().uri("/api/partner/events").header(HEADER, KEY).exchange();
    }

    private Event publish(Event event) {
        return eventService.publish(organizer.id(), event.getId());
    }

    private static EventData data(String name, Instant startsAt) {
        return new EventData(name, startsAt, "Bar da API", 5, 5000);
    }

    private static Instant at(String local) {
        return LocalDateTime.parse(local).atZone(EventService.ZONE).toInstant();
    }

    private static List<Object> ids(List<Map<String, Object>> items) {
        return items.stream().map(item -> item.get("id")).toList();
    }

    private static Map<String, Object> item(List<Map<String, Object>> items, String id) {
        return items.stream().filter(item -> id.equals(item.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("evento " + id + " fora da lista: " + items));
    }
}
