package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** EventService: criar, editar e publicar com R01, R02, R03 e o bloqueio de cancelado (R11). */
class EventServiceIntegrationTest extends IntegrationTestBase {

    private static final String FUTURO = "2030-12-05T21:00";
    private static final Instant FUTURO_INSTANT = Instant.parse("2030-12-06T00:00:00Z");
    private static final String PASSADO = "2020-01-10T20:00";
    private static final String PAST_MESSAGE = "A data de início precisa estar no futuro.";

    @Autowired
    EventService eventService;
    @Autowired
    EventCatalog catalog;

    private Long a;
    private Long b;

    @BeforeEach
    void setUp() {
        a = testUsers.organizerA().id();
        b = testUsers.organizerB().id();
    }

    // ---------------------------------------------------------------- criar

    @Test
    void criaRascunhoComIdDeEventoEPublishedAtNulo() {
        Event event = eventService.create(a, new EventForm("  Jazz no Porão ", FUTURO, " Porão ", "5", "100,00"));

        assertThat(event.getId()).matches("^evt_[a-z0-9]{8}$");
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getPublishedAt()).isNull();
        assertThat(event.getCancelledAt()).isNull();
        assertThat(row(event.getId())).containsEntry("organizer_id", a)
                .containsEntry("name", "Jazz no Porão")
                .containsEntry("venue", "Porão")
                .containsEntry("capacity", 5)
                .containsEntry("price_cents", 10000L)
                .containsEntry("status", "DRAFT")
                .containsEntry("published_at", null)
                .containsEntry("cancelled_at", null);
        assertThat(startsAt(event.getId())).isEqualTo(FUTURO_INSTANT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"100", "100,00", "100.00"})
    void criaComOsTresFormatosDePreco(String price) {
        Event event = eventService.create(a, new EventForm("Show", FUTURO, "Bar", "5", price));
        assertThat(row(event.getId())).containsEntry("price_cents", 10000L);
    }

    @Test
    void criaComDadosTipados() {
        Instant startsAt = clock.instant().plus(Duration.ofDays(10));
        Event event = eventService.create(a, new EventData("Show", startsAt, "Bar", 3, 4500));
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getStartsAt()).isEqualTo(startsAt);
        assertThat(row(event.getId())).containsEntry("capacity", 3).containsEntry("price_cents", 4500L);
    }

    @Test
    void criacaoInvalidaNaoGravaNadaETrazTodasAsViolacoes() {
        assertThatThrownBy(() -> eventService.create(a, new EventForm("", FUTURO, "Bar", "2.5", "0")))
                .isInstanceOfSatisfying(EventValidationException.class, e -> assertThat(e.violations())
                        .containsExactly(
                                new FieldViolation("name", "Informe o nome do evento."),
                                new FieldViolation("capacity",
                                        "A lotação deve ser um número inteiro maior ou igual a 1."),
                                new FieldViolation("price", "O preço deve ser maior que zero.")));
        assertThat(eventCount()).isZero();
    }

    @Test
    void r01NaCriacao() {
        assertViolation(() -> eventService.create(a, new EventForm("Show", PASSADO, "Bar", "5", "100")),
                "startsAt", PAST_MESSAGE);
        assertViolation(() -> eventService.create(a, new EventForm("Show", "2026-12-30T12:00", "Bar", "5", "100")),
                "startsAt", PAST_MESSAGE);
        assertViolation(() -> eventService.create(a, new EventData("Show", clock.instant(), "Bar", 5, 100)),
                "startsAt", PAST_MESSAGE);
        assertThat(eventCount()).isZero();
        assertThat(eventService.create(a, new EventForm("Show", "2026-12-30T12:01", "Bar", "5", "100")).getStatus())
                .isEqualTo(EventStatus.DRAFT);
    }

    // ---------------------------------------------------------------- catálogo (R02)

    @Test
    void nasceRascunhoForaDoCatalogoEEntraDepoisDePublicado() {
        Event event = eventService.create(a, new EventForm("Show", FUTURO, "Bar", "5", "100"));
        assertThat(catalog.listOnSale()).isEmpty();
        assertThat(catalog.findOnSale(event.getId())).isEmpty();

        eventService.publish(a, event.getId());

        assertThat(catalog.listOnSale()).extracting(Event::getId).containsExactly(event.getId());
        assertThat(catalog.findOnSale(event.getId())).isPresent();
    }

    // ---------------------------------------------------------------- lista

    @Test
    void listaSoOsPropriosEmTodosOsStatusPorDataEDepoisPorId() {
        Instant now = clock.instant();
        clock.setInstant(now.plus(Duration.ofDays(5)));
        Event later = fixtures.draftEvent(a);
        clock.setInstant(now);
        Event published = fixtures.publishedEvent(a);
        Event cancelled = fixtures.cancelledEvent(a, 5, 10000); // mesmo startsAt do publicado
        clock.setInstant(now.minus(Duration.ofDays(2)));
        Event earlier = fixtures.draftEvent(a);
        clock.setInstant(now);
        fixtures.publishedEvent(b);

        List<String> sameStart = List.of(published.getId(), cancelled.getId()).stream().sorted().toList();
        assertThat(eventService.listOwned(a)).extracting(Event::getId)
                .containsExactly(earlier.getId(), sameStart.get(0), sameStart.get(1), later.getId());
        assertThat(eventService.listOwned(testUsers.newOrganizer().id())).isEmpty();
    }

    // ---------------------------------------------------------------- editar

    @ParameterizedTest
    @EnumSource(value = EventStatus.class, names = {"DRAFT", "PUBLISHED"})
    void todosOsCamposEditaveisPassandoPelosTriggers(EventStatus status) {
        Event event = fixtures.event(a, status, 5, 10000);
        Instant publishedAt = event.getPublishedAt();
        clock.advance(Duration.ofMinutes(10));

        Event edited = eventService.update(a, event.getId(),
                new EventForm(" Novo nome ", "2031-01-15T19:00", " Teatro Novo ", "7", "120,50"));

        assertThat(edited.getStatus()).isEqualTo(status);
        assertThat(row(event.getId())).containsEntry("name", "Novo nome")
                .containsEntry("venue", "Teatro Novo")
                .containsEntry("capacity", 7)
                .containsEntry("price_cents", 12050L)
                .containsEntry("status", status.name())
                .containsEntry("cancelled_at", null);
        assertThat(startsAt(event.getId())).isEqualTo(Instant.parse("2031-01-15T22:00:00Z"));
        assertThat(publishedAt(event.getId())).isEqualTo(publishedAt);
    }

    @Test
    void edicaoComDadosTipados() {
        Event event = fixtures.publishedEvent(a);
        Instant startsAt = clock.instant().plus(Duration.ofDays(40));
        eventService.update(a, event.getId(), new EventData("Outro", startsAt, "Outro local", 12, 999));
        assertThat(row(event.getId())).containsEntry("name", "Outro").containsEntry("capacity", 12)
                .containsEntry("price_cents", 999L).containsEntry("status", "PUBLISHED");
        assertThat(startsAt(event.getId())).isEqualTo(startsAt);
    }

    @ParameterizedTest
    @EnumSource(value = EventStatus.class, names = {"DRAFT", "PUBLISHED"})
    void r01NaEdicao(EventStatus status) {
        Event event = fixtures.event(a, status, 5, 10000);
        assertViolation(() -> eventService.update(a, event.getId(), new EventForm("Editado", PASSADO, "Bar", "5",
                "100")), "startsAt", PAST_MESSAGE);
        assertThat(row(event.getId())).containsEntry("name", "Evento de teste");
        assertThat(startsAt(event.getId())).isEqualTo(event.getStartsAt());
    }

    @Test
    void eventoCujaDataJaPassouNaoAceitaEdicaoNemMantendoAData() {
        Event event = fixtures.publishedEvent(a); // startsAt = agora + 30 dias
        clock.setInstant(event.getStartsAt().plus(Duration.ofMinutes(1)));
        EventForm same = EventForm.of(event);
        same.setCapacity("6");
        same.setPrice("150");

        assertViolation(() -> eventService.update(a, event.getId(), same), "startsAt", PAST_MESSAGE);
        assertViolation(() -> eventService.update(a, event.getId(), new EventData(event.getName(),
                event.getStartsAt(), event.getVenue(), 6, 15000)), "startsAt", PAST_MESSAGE);
        clock.setInstant(event.getStartsAt());
        assertViolation(() -> eventService.update(a, event.getId(), EventForm.of(event)), "startsAt", PAST_MESSAGE);

        assertThat(row(event.getId())).containsEntry("capacity", 10).containsEntry("price_cents", 10000L);
    }

    @Test
    void r03LotacaoAbaixoIgualEAcimaDasOcupadas() {
        Event event = fixtures.publishedEvent(a, 5, 10000);
        for (TicketStatus status : List.of(TicketStatus.PENDING, TicketStatus.CONFIRMED, TicketStatus.CONFIRMED,
                TicketStatus.DECLINED, TicketStatus.CANCELLED)) {
            fixtures.ticket(event.getId(), status);
        }

        assertViolation(() -> eventService.update(a, event.getId(), form(event, "2")), "capacity",
                "A lotação não pode ficar menor que as vagas ocupadas (3).");
        assertThat(row(event.getId())).containsEntry("capacity", 5);

        eventService.update(a, event.getId(), form(event, "3"));
        assertThat(row(event.getId())).containsEntry("capacity", 3);

        eventService.update(a, event.getId(), form(event, "8"));
        assertThat(row(event.getId())).containsEntry("capacity", 8);
    }

    @Test
    void r03JuntoComOutrasViolacoes() {
        Event event = fixtures.publishedEvent(a, 5, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        assertThatThrownBy(() -> eventService.update(a, event.getId(), new EventForm("", FUTURO, "Bar", "1", "abc")))
                .isInstanceOfSatisfying(EventValidationException.class, e -> assertThat(e.violations())
                        .containsExactly(
                                new FieldViolation("name", "Informe o nome do evento."),
                                new FieldViolation("capacity",
                                        "A lotação não pode ficar menor que as vagas ocupadas (2)."),
                                new FieldViolation("price",
                                        "Informe o preço em reais, como 100, 100,00 ou 100.00.")));
    }

    @Test
    void mudarOPrecoNaoAlteraOsIngressosExistentes() {
        Event event = fixtures.publishedEvent(a, 5, 10000);
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Ticket pending = fixtures.ticket(event.getId(), TicketStatus.PENDING);

        eventService.update(a, event.getId(), new EventForm("Evento de teste", FUTURO, "Local de teste", "5",
                "150,00"));

        assertThat(row(event.getId())).containsEntry("price_cents", 15000L);
        assertThat(jdbc.queryForObject("select price_cents from tickets where id = ?", Long.class, confirmed.getId()))
                .isEqualTo(10000L);
        assertThat(jdbc.queryForObject("select price_cents from tickets where id = ?", Long.class, pending.getId()))
                .isEqualTo(10000L);
        assertThat(jdbc.queryForList("select status from tickets where event_id = ? order by status", String.class,
                event.getId())).containsExactly("CONFIRMED", "PENDING");
    }

    // ---------------------------------------------------------------- publicar

    @Test
    void publicaComPublishedAtDoRelogioESegundaVezSemEfeito() {
        Event event = eventService.create(a, new EventForm("Show", FUTURO, "Bar", "5", "100"));
        clock.advance(Duration.ofMinutes(3));
        Instant first = clock.instant();

        Event published = eventService.publish(a, event.getId());
        assertThat(published.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(published.getPublishedAt()).isEqualTo(first);
        assertThat(row(event.getId())).containsEntry("status", "PUBLISHED");
        assertThat(publishedAt(event.getId())).isEqualTo(first);

        clock.advance(Duration.ofHours(1));
        Event again = eventService.publish(a, event.getId());
        assertThat(again.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(again.getPublishedAt()).isEqualTo(first);
        assertThat(publishedAt(event.getId())).isEqualTo(first);
    }

    @Test
    void rascunhoComDataPassadaPodeSerPublicado() {
        Event draft = fixtures.draftEvent(a);
        clock.setInstant(draft.getStartsAt().plus(Duration.ofDays(1)));

        Event published = eventService.publish(a, draft.getId());

        assertThat(published.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(catalog.findOnSale(draft.getId())).isPresent();
    }

    // ---------------------------------------------------------------- cancelado (R11)

    @Test
    void edicaoEPublicacaoDeCanceladoLancamExcecaoENadaMuda() {
        Event event = fixtures.cancelledEvent(a, 5, 10000);
        Map<String, Object> before = row(event.getId());
        Instant cancelledAt = jdbc.queryForObject("select cancelled_at from events where id = ?", Timestamp.class,
                event.getId()).toInstant();
        clock.advance(Duration.ofMinutes(5));

        assertThatThrownBy(() -> eventService.update(a, event.getId(), new EventForm("Outro", FUTURO, "X", "50",
                "999"))).isInstanceOfSatisfying(EventCancelledException.class,
                e -> assertThat(e.eventId()).isEqualTo(event.getId()));
        assertThatThrownBy(() -> eventService.update(a, event.getId(), new EventData("Outro", FUTURO_INSTANT, "X", 50,
                99900))).isInstanceOf(EventCancelledException.class);
        assertThatThrownBy(() -> eventService.publish(a, event.getId()))
                .isInstanceOf(EventCancelledException.class);

        assertThat(row(event.getId())).isEqualTo(before).containsEntry("status", "CANCELLED");
        assertThat(jdbc.queryForObject("select cancelled_at from events where id = ?", Timestamp.class,
                event.getId()).toInstant()).isEqualTo(cancelledAt);
    }

    @Test
    void ordemDasVerificacoes404Depois409Depois422() {
        Event cancelled = fixtures.cancelledEvent(a, 5, 10000);
        Event published = fixtures.publishedEvent(a);
        EventForm invalid = new EventForm("", PASSADO, "", "0", "0");

        assertThatThrownBy(() -> eventService.update(b, cancelled.getId(), invalid))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> eventService.update(a, "evt_zzzzzzzz", invalid))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> eventService.update(a, cancelled.getId(), invalid))
                .isExactlyInstanceOf(EventCancelledException.class);
        assertThatThrownBy(() -> eventService.update(a, published.getId(), invalid))
                .isExactlyInstanceOf(EventValidationException.class);

        assertThatThrownBy(() -> eventService.publish(b, cancelled.getId()))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> eventService.publish(b, published.getId()))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> eventService.publish(a, cancelled.getId()))
                .isExactlyInstanceOf(EventCancelledException.class);
    }

    @Test
    void outroOrganizadorNaoEditaNemPublica() {
        Event event = fixtures.draftEvent(a);
        Map<String, Object> before = row(event.getId());
        assertThatThrownBy(() -> eventService.update(b, event.getId(), new EventForm("Sequestrado", FUTURO, "X", "9",
                "1"))).isInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> eventService.publish(b, event.getId()))
                .isInstanceOf(OrganizerEventNotFoundException.class);
        assertThat(row(event.getId())).isEqualTo(before);
    }

    // ---------------------------------------------------------------- apoio

    private static EventForm form(Event event, String capacity) {
        EventForm form = EventForm.of(event);
        form.setCapacity(capacity);
        return form;
    }

    private static void assertViolation(ThrowingCallable call, String field, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(EventValidationException.class,
                e -> assertThat(e.violations()).containsExactly(new FieldViolation(field, message)));
    }

    private Map<String, Object> row(String id) {
        return jdbc.queryForMap("""
                select organizer_id, name, venue, capacity, price_cents, status, published_at, cancelled_at
                from events where id = ?""", id);
    }

    private Instant startsAt(String id) {
        return jdbc.queryForObject("select starts_at from events where id = ?", Timestamp.class, id)
                .toInstant();
    }

    private Instant publishedAt(String id) {
        Timestamp ts = jdbc.queryForObject("select published_at from events where id = ?",
                Timestamp.class, id);
        return ts == null ? null : ts.toInstant();
    }

    private int eventCount() {
        return jdbc.queryForObject("select count(*) from events", Integer.class);
    }
}
