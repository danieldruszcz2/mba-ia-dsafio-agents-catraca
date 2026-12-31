package br.com.catraca.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.PaymentJob;
import br.com.catraca.domain.PaymentOutcome;
import br.com.catraca.domain.Role;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** O pacote de apoio a testes funciona como as outras features esperam. */
class TestSupportIntegrationTest extends IntegrationTestBase {

    @Autowired
    Clock injectedClock;
    @Autowired
    ApplicationContext context;
    @Autowired
    PasswordEncoder passwordEncoder;

    private long organizerId;
    private long participantId;

    @BeforeEach
    void setUp() {
        organizerId = insertUser("ORGANIZER", "org.fixture@teste.catraca");
        participantId = insertUser("PARTICIPANT", "par.fixture@teste.catraca");
    }

    // ---------------------------------------------------------------- DatabaseCleaner

    @Test
    void cleanerEsvaziaAsQuatroTabelasEReiniciaAsIdentidades() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        fixtures.paymentJob(ticket.getId(), PaymentOutcome.APPROVE, clock.instant());

        databaseCleaner.clean();

        for (String table : List.of("users", "events", "tickets", "payment_jobs")) {
            assertThat(jdbc.queryForObject("select count(*) from " + table, Integer.class)).as(table).isZero();
        }
        assertThat(insertUser("PARTICIPANT", "depois@teste.catraca")).isEqualTo(1L);
    }

    // ---------------------------------------------------------------- AdjustableClock

    @Test
    void relogioAjustavelEOClockInjetado() {
        assertThat(injectedClock).isSameAs(clock);
        assertThat(context.getBean(Clock.class)).isSameAs(clock);
    }

    @Test
    void relogioComecaCongeladoNoInstantePadrao() {
        assertThat(AdjustableClock.DEFAULT_INSTANT).isEqualTo(Instant.parse("2026-12-30T15:00:00Z"));
        assertThat(clock.instant()).isEqualTo(AdjustableClock.DEFAULT_INSTANT);
        assertThat(ZonedDateTime.now(clock).toOffsetDateTime()).hasToString("2026-12-30T12:00-03:00");
        assertThat(clock.getZone()).isEqualTo(ZoneId.of("America/Sao_Paulo"));
    }

    @Test
    void relogioAvancaCongelaEVoltaNoReset() {
        clock.advance(Duration.ofMinutes(90));
        assertThat(clock.instant()).isEqualTo(Instant.parse("2026-12-30T16:30:00Z"));
        clock.setInstant(Instant.parse("2030-01-01T00:00:00Z"));
        assertThat(clock.instant()).isEqualTo(Instant.parse("2030-01-01T00:00:00Z"));
        clock.reset();
        assertThat(clock.instant()).isEqualTo(AdjustableClock.DEFAULT_INSTANT);
    }

    @Test
    void relogioDoSistemaComDeslocamento() {
        clock.useSystemTime();
        Instant before = Instant.now();
        Instant read = clock.instant();
        assertThat(read).isBetween(before.minusSeconds(1), Instant.now().plusSeconds(1));
        clock.advance(Duration.ofHours(2));
        assertThat(clock.instant()).isAfter(Instant.now().plus(Duration.ofMinutes(119)));
        clock.reset();
        assertThat(clock.instant()).isEqualTo(AdjustableClock.DEFAULT_INSTANT);
    }

    @Test
    void withZoneLeOMesmoInstante() {
        Clock utc = clock.withZone(ZoneId.of("UTC"));
        assertThat(utc.getZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(utc.instant()).isEqualTo(clock.instant());
        clock.advance(Duration.ofSeconds(30));
        assertThat(utc.instant()).isEqualTo(clock.instant());
        assertThat(clock.withZone(clock.getZone())).isSameAs(clock);
    }

    // ---------------------------------------------------------------- DomainFixtures: eventos

    @Test
    void rascunhoPadrao() {
        Event event = fixtures.draftEvent(organizerId);
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getName()).isEqualTo("Evento de teste");
        assertThat(event.getVenue()).isEqualTo("Local de teste");
        assertThat(event.getStartsAt()).isEqualTo(clock.instant().plus(Duration.ofDays(30)));
        assertThat(event.getCapacity()).isEqualTo(10);
        assertThat(event.getPriceCents()).isEqualTo(10000);
        assertThat(event.getOrganizerId()).isEqualTo(organizerId);
        assertThat(eventStatus(event.getId())).isEqualTo("DRAFT");
    }

    @ParameterizedTest
    @EnumSource(EventStatus.class)
    void eventoEmCadaStatusPelosTriggers(EventStatus status) {
        Event event = fixtures.event(organizerId, status, 3, 4500);
        assertThat(event.getStatus()).isEqualTo(status);
        assertThat(event.getCapacity()).isEqualTo(3);
        assertThat(event.getPriceCents()).isEqualTo(4500);
        assertThat(eventStatus(event.getId())).isEqualTo(status.name());
        assertThat(event.getPublishedAt()).isEqualTo(status == EventStatus.DRAFT ? null : clock.instant());
        assertThat(event.getCancelledAt()).isEqualTo(status == EventStatus.CANCELLED ? clock.instant() : null);
    }

    @Test
    void atalhosDeEvento() {
        assertThat(fixtures.publishedEvent(organizerId).getStatus()).isEqualTo(EventStatus.PUBLISHED);
        Event published = fixtures.publishedEvent(organizerId, 2, 777);
        assertThat(published.getCapacity()).isEqualTo(2);
        assertThat(published.getPriceCents()).isEqualTo(777);
        assertThat(fixtures.draftEvent(organizerId, 4, 888).getCapacity()).isEqualTo(4);
        Event cancelled = fixtures.cancelledEvent(organizerId, 5, 999);
        assertThat(cancelled.isCancelled()).isTrue();
    }

    @Test
    void cancelDeEventoExistenteNaoMexeNosIngressos() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Ticket pending = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        clock.advance(Duration.ofMinutes(5));

        Event cancelled = fixtures.cancel(event.getId());

        assertThat(cancelled.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(cancelled.getCancelledAt()).isEqualTo(clock.instant());
        assertThat(ticketStatus(confirmed.getId())).isEqualTo("CONFIRMED");
        assertThat(ticketStatus(pending.getId())).isEqualTo("PENDING");
        // quem simula a F07 estorna/cancela cada ingresso depois
        assertThat(fixtures.refund(confirmed.getId()).getStatus()).isEqualTo(TicketStatus.REFUNDED);
    }

    @Test
    void cancelDeRascunhoLancaIllegalState() {
        Event draft = fixtures.draftEvent(organizerId);
        assertThatThrownBy(() -> fixtures.cancel(draft.getId())).isInstanceOf(IllegalStateException.class);
        assertThat(eventStatus(draft.getId())).isEqualTo("DRAFT");
    }

    // ---------------------------------------------------------------- DomainFixtures: ingressos

    @ParameterizedTest
    @EnumSource(TicketStatus.class)
    void ingressoDeParceiroEmCadaStatusPelosTriggers(TicketStatus status) {
        Event event = fixtures.publishedEvent(organizerId, 10, 12300);
        Ticket ticket = fixtures.ticket(event.getId(), status);
        assertThat(ticket.getStatus()).isEqualTo(status);
        assertThat(ticket.getChannel()).isEqualTo(TicketChannel.PARTNER_API);
        assertThat(ticket.getParticipantId()).isNull();
        assertThat(ticket.getBuyerEmail()).isEqualTo("parceiro@teste.catraca");
        assertThat(ticket.getCardLast4()).isEqualTo("0001");
        assertThat(ticket.getPriceCents()).isEqualTo(12300);
        assertThat(ticket.getCode()).matches("^[A-HJ-NP-Z2-9]{8}$");
        assertThat(ticket.getCreatedAt()).isEqualTo(clock.instant());
        assertThat(ticket.getCheckedInAt()).isNull();
        assertThat(ticketStatus(ticket.getId())).isEqualTo(status.name());
    }

    @ParameterizedTest
    @EnumSource(TicketStatus.class)
    void ingressoDaVitrineEmCadaStatus(TicketStatus status) {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket ticket = fixtures.storefrontTicket(event.getId(), participantId, status);
        assertThat(ticket.getStatus()).isEqualTo(status);
        assertThat(ticket.getChannel()).isEqualTo(TicketChannel.STOREFRONT);
        assertThat(ticket.getParticipantId()).isEqualTo(participantId);
        assertThat(ticket.getBuyerEmail()).isEqualTo("par.fixture@teste.catraca");
        assertThat(ticketStatus(ticket.getId())).isEqualTo(status.name());
    }

    @Test
    void precoExplicitoEPrecoAtualDoEvento() {
        Event event = fixtures.publishedEvent(organizerId, 10, 10000);
        assertThat(fixtures.ticket(event.getId(), TicketStatus.CONFIRMED, 15000).getPriceCents()).isEqualTo(15000);
        assertThat(fixtures.ticket(event.getId(), TicketStatus.CONFIRMED).getPriceCents()).isEqualTo(10000);
        assertThat(jdbc.queryForObject("select sum(price_cents) from tickets where event_id = ?", Long.class,
                event.getId())).isEqualTo(25000);
    }

    @Test
    void formaCompletaComCheckIn() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED, TicketChannel.STOREFRONT,
                participantId, 5000, true);
        assertThat(confirmed.getStatus()).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(confirmed.getCheckedInAt()).isEqualTo(clock.instant());
        assertThat(confirmed.getPriceCents()).isEqualTo(5000);

        Ticket refunded = fixtures.ticket(event.getId(), TicketStatus.REFUNDED, TicketChannel.PARTNER_API, null, 6000,
                true);
        assertThat(refunded.getStatus()).isEqualTo(TicketStatus.REFUNDED);
        assertThat(refunded.getCheckedInAt()).isEqualTo(clock.instant());
        assertThat(jdbc.queryForObject("select checked_in_at is not null from tickets where id = ?", Boolean.class,
                refunded.getId())).isTrue();
    }

    @Test
    void formaCompletaRecusaCombinacoesIncoerentes() {
        Event event = fixtures.publishedEvent(organizerId);
        String id = event.getId();
        assertThatThrownBy(() -> fixtures.ticket(id, TicketStatus.PENDING, TicketChannel.PARTNER_API, null, 100, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixtures.ticket(id, TicketStatus.PENDING, TicketChannel.STOREFRONT, null, 100, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixtures.ticket(id, TicketStatus.PENDING, TicketChannel.PARTNER_API, participantId, 100,
                false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select count(*) from tickets", Integer.class)).isZero();
    }

    @Test
    void checkedInTicket() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket ticket = fixtures.checkedInTicket(event.getId());
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(ticket.isCheckedIn()).isTrue();
        assertThat(ticket.getCheckedInAt()).isEqualTo(clock.instant());
    }

    @Test
    void checkInEmConfirmadoFuncionaEEmOutroStatusLancaIllegalState() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        clock.advance(Duration.ofMinutes(1));
        Ticket checked = fixtures.checkIn(confirmed.getId());
        assertThat(checked.getCheckedInAt()).isEqualTo(clock.instant());
        assertThat(checked.getStatus()).isEqualTo(TicketStatus.CONFIRMED);

        assertThatThrownBy(() -> fixtures.checkIn(confirmed.getId())).isInstanceOf(IllegalStateException.class);
        for (TicketStatus status : List.of(TicketStatus.PENDING, TicketStatus.DECLINED, TicketStatus.CANCELLED,
                TicketStatus.REFUNDED)) {
            Ticket other = fixtures.ticket(event.getId(), status);
            assertThatThrownBy(() -> fixtures.checkIn(other.getId())).as(status.name())
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void refundDeIngressoComCheckInMantemOCheckedInAt() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket ticket = fixtures.checkedInTicket(event.getId());
        Instant checkedInAt = ticket.getCheckedInAt();
        clock.advance(Duration.ofHours(1));

        Ticket refunded = fixtures.refund(ticket.getId());

        assertThat(refunded.getStatus()).isEqualTo(TicketStatus.REFUNDED);
        assertThat(refunded.getCheckedInAt()).isEqualTo(checkedInAt);
        assertThatThrownBy(() -> fixtures.refund(fixtures.ticket(event.getId(), TicketStatus.PENDING).getId()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void jobDePagamentoNaoProcessado() {
        Event event = fixtures.publishedEvent(organizerId);
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Instant due = clock.instant().plusSeconds(3);
        PaymentJob job = fixtures.paymentJob(ticket.getId(), PaymentOutcome.DECLINE, due);
        assertThat(job.getId()).isNotNull();
        assertThat(job.getTicketId()).isEqualTo(ticket.getId());
        assertThat(job.getOutcome()).isEqualTo(PaymentOutcome.DECLINE);
        assertThat(job.getDueAt()).isEqualTo(due);
        assertThat(job.isProcessed()).isFalse();
    }

    // ---------------------------------------------------------------- TestUsers

    @Test
    void contasDaSeedComNomesEmailsEPapeis() {
        CurrentUser a = testUsers.organizerA();
        CurrentUser b = testUsers.organizerB();
        CurrentUser p = testUsers.participant();
        assertThat(a.name()).isEqualTo("Organizador A");
        assertThat(a.email()).isEqualTo("organizador.a@catraca.test");
        assertThat(a.role()).isEqualTo(Role.ORGANIZER);
        assertThat(b.name()).isEqualTo("Organizador B");
        assertThat(b.email()).isEqualTo("organizador.b@catraca.test");
        assertThat(b.role()).isEqualTo(Role.ORGANIZER);
        assertThat(p.name()).isEqualTo("Participante");
        assertThat(p.email()).isEqualTo("participante@catraca.test");
        assertThat(p.role()).isEqualTo(Role.PARTICIPANT);
        assertThat(testUsers.organizerA()).isEqualTo(a);
        assertThat(jdbc.queryForObject("select count(*) from users where email like '%@catraca.test'", Integer.class))
                .isEqualTo(3);
        String hash = jdbc.queryForObject("select password_hash from users where id = ?", String.class, a.id());
        assertThat(passwordEncoder.matches(TestUsers.PASSWORD, hash)).isTrue();
    }

    @Test
    void contasNovasComEmailUnico() {
        CurrentUser o1 = testUsers.newOrganizer();
        CurrentUser o2 = testUsers.newOrganizer();
        CurrentUser p1 = testUsers.newParticipant();
        assertThat(o1.email()).matches("^organizador\\.\\d+@teste\\.catraca$").isNotEqualTo(o2.email());
        assertThat(o1.role()).isEqualTo(Role.ORGANIZER);
        assertThat(p1.email()).matches("^participante\\.\\d+@teste\\.catraca$");
        assertThat(p1.role()).isEqualTo(Role.PARTICIPANT);
        assertThat(o1.id()).isNotEqualTo(o2.id());
    }

    @Test
    void createNormalizaOEmailECodificaASenha() {
        CurrentUser user = testUsers.create("  Bia  ", "  Bia.Teste@Exemplo.COM ", "segredo1", Role.PARTICIPANT);
        assertThat(user.name()).isEqualTo("Bia");
        assertThat(user.email()).isEqualTo("bia.teste@exemplo.com");
        String hash = jdbc.queryForObject("select password_hash from users where id = ?", String.class, user.id());
        assertThat(hash).startsWith("$2a$10$");
        assertThat(passwordEncoder.matches("segredo1", hash)).isTrue();
    }

    @Test
    void asAutenticaOMockMvcComOCurrentUser() {
        CurrentUser organizer = testUsers.organizerA();
        assertThat(mvc.get().uri("/organizador").with(testUsers.as(organizer))).hasStatusOk().bodyText()
                .contains("Olá, Organizador A");
        assertThat(mvc.get().uri("/organizador").with(testUsers.as(testUsers.participant()))).hasStatus(403);
        assertThat(mvc.get().uri("/organizador")).hasStatus(302);
    }

    // ---------------------------------------------------------------- BrowserSession

    @Test
    void navegadorFazLoginPostComCsrfELogout() {
        BrowserSession browser = newBrowser();
        assertThat(browser.session()).isNull();
        String token = browser.csrfToken();
        assertThat(token).isNotBlank();
        assertThat(browser.session()).isNotNull();

        MvcTestResult login = browser.loginAs(testUsers.organizerA());
        assertThat(login).hasStatus(302);
        assertThat(login.getResponse().getHeader("Location")).isEqualTo("/organizador");
        assertThat(browser.get("/organizador")).hasStatusOk();

        MvcTestResult logout = browser.logout();
        assertThat(logout).hasStatus(302);
        assertThat(logout.getResponse().getHeader("Location")).isEqualTo("/entrar?saiu");
        assertThat(browser.get("/organizador")).hasStatus(302);
    }

    @Test
    void navegadorSemCsrfRecebe403() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.organizerA());
        assertThat(browser.postWithoutCsrf("/sair")).hasStatus(403);
        assertThat(browser.get("/organizador")).hasStatusOk();
    }

    @Test
    void loginComSenhaErradaDevolveO302DeErro() {
        testUsers.participant();
        MvcTestResult result = newBrowser().login("participante@catraca.test", "errada");
        assertThat(result).hasStatus(302);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/entrar?erro");
    }

    // ---------------------------------------------------------------- apoio

    private long insertUser(String role, String email) {
        return jdbc.queryForObject(
                "insert into users (name, email, password_hash, role) values ('Fixture', ?, '$2a$10$x', ?) returning id",
                Long.class, email, role);
    }

    private String eventStatus(String id) {
        return jdbc.queryForObject("select status from events where id = ?", String.class, id);
    }

    private String ticketStatus(String id) {
        return jdbc.queryForObject("select status from tickets where id = ?", String.class, id);
    }
}
