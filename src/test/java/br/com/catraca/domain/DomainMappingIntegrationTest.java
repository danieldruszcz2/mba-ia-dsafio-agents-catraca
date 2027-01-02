package br.com.catraca.domain;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Mapeamento JPA ↔ esquema V1: ida e volta de cada entidade, enums como texto, Instant e @DynamicUpdate. */
class DomainMappingIntegrationTest extends IntegrationTestBase {

    /** Instante com microssegundos (precisão do timestamptz). */
    private static final Instant PRECISE = Instant.parse("2027-03-04T05:06:07.123456Z");

    @Autowired
    UserRepository users;
    @Autowired
    EventRepository events;
    @Autowired
    TicketRepository tickets;
    @Autowired
    PaymentJobRepository paymentJobs;
    @Autowired
    PlatformTransactionManager transactionManager;

    private TransactionTemplate tx;
    private User organizer;
    private User participant;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        organizer = users.save(User.create("Org", "org@teste.catraca", "$2a$10$abc", Role.ORGANIZER));
        participant = users.save(User.create("Par", "par@teste.catraca", "$2a$10$def", Role.PARTICIPANT));
    }

    @Test
    void usuarioIdaEVolta() {
        User loaded = users.findById(organizer.getId()).orElseThrow();
        assertThat(loaded.getId()).isPositive();
        assertThat(loaded.getName()).isEqualTo("Org");
        assertThat(loaded.getEmail()).isEqualTo("org@teste.catraca");
        assertThat(loaded.getPasswordHash()).isEqualTo("$2a$10$abc");
        assertThat(loaded.getRole()).isEqualTo(Role.ORGANIZER);
        assertThat(users.findByEmail("par@teste.catraca")).get().extracting(User::getId).isEqualTo(participant.getId());
        assertThat(users.existsByEmail("org@teste.catraca")).isTrue();
        assertThat(users.existsByEmail("ninguem@teste.catraca")).isFalse();
        assertThat(jdbc.queryForObject("select role from users where id = ?", String.class, organizer.getId()))
                .isEqualTo("ORGANIZER");
    }

    @Test
    void eventoIdaEVoltaComTodosOsCampos() {
        Event event = Event.draft(organizer.getId(), "Jazz no Porão", PRECISE, "Porão", 50, 12345);
        events.save(event);
        tx.executeWithoutResult(s -> {
            Event e = events.findById(event.getId()).orElseThrow();
            e.publish(PRECISE.plusSeconds(1));
        });
        tx.executeWithoutResult(s -> events.findById(event.getId()).orElseThrow().cancel(PRECISE.plusSeconds(2)));

        Event loaded = events.findById(event.getId()).orElseThrow();
        assertThat(loaded.getId()).isEqualTo(event.getId()).matches("^evt_[a-z0-9]{8}$");
        assertThat(loaded.getOrganizerId()).isEqualTo(organizer.getId());
        assertThat(loaded.getName()).isEqualTo("Jazz no Porão");
        assertThat(loaded.getStartsAt()).isEqualTo(PRECISE);
        assertThat(loaded.getVenue()).isEqualTo("Porão");
        assertThat(loaded.getCapacity()).isEqualTo(50);
        assertThat(loaded.getPriceCents()).isEqualTo(12345);
        assertThat(loaded.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(loaded.getPublishedAt()).isEqualTo(PRECISE.plusSeconds(1));
        assertThat(loaded.getCancelledAt()).isEqualTo(PRECISE.plusSeconds(2));
        assertThat(loaded.isNew()).isFalse();

        Map<String, Object> row = jdbc.queryForMap("select status, starts_at = ?::timestamptz as same from events where id = ?",
                "2027-03-04T05:06:07.123456Z", event.getId());
        assertThat(row).containsEntry("status", "CANCELLED").containsEntry("same", true);
    }

    @Test
    void ingressoIdaEVoltaComTodosOsCampos() {
        Event event = fixtures.publishedEvent(organizer.getId());
        Ticket ticket = Ticket.pending(event.getId(), "K7Q2M9XA", 9900, TicketChannel.STOREFRONT, participant.getId(),
                "par@teste.catraca", "4242", PRECISE);
        tickets.save(ticket);
        tx.executeWithoutResult(s -> tickets.findById(ticket.getId()).orElseThrow().confirm());
        tx.executeWithoutResult(s -> tickets.findById(ticket.getId()).orElseThrow().checkIn(PRECISE.plusSeconds(5)));

        Ticket loaded = tickets.findById(ticket.getId()).orElseThrow();
        assertThat(loaded.getId()).isEqualTo(ticket.getId()).matches("^tkt_[a-z0-9]{8}$");
        assertThat(loaded.getEventId()).isEqualTo(event.getId());
        assertThat(loaded.getCode()).isEqualTo("K7Q2M9XA");
        assertThat(loaded.getStatus()).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(loaded.getPriceCents()).isEqualTo(9900);
        assertThat(loaded.getChannel()).isEqualTo(TicketChannel.STOREFRONT);
        assertThat(loaded.getParticipantId()).isEqualTo(participant.getId());
        assertThat(loaded.getBuyerEmail()).isEqualTo("par@teste.catraca");
        assertThat(loaded.getCardLast4()).isEqualTo("4242");
        assertThat(loaded.getCreatedAt()).isEqualTo(PRECISE);
        assertThat(loaded.getCheckedInAt()).isEqualTo(PRECISE.plusSeconds(5));
        assertThat(loaded.isCheckedIn()).isTrue();

        assertThat(jdbc.queryForObject("select status || ' ' || channel from tickets where id = ?", String.class,
                ticket.getId())).isEqualTo("CONFIRMED STOREFRONT");
    }

    @Test
    void ingressoDeParceiroSemParticipante() {
        Event event = fixtures.publishedEvent(organizer.getId());
        Ticket ticket = tickets.save(Ticket.pending(event.getId(), "ABCDEFGH", 100, TicketChannel.PARTNER_API, null,
                "api@example.com", "0002", PRECISE));
        Ticket loaded = tickets.findById(ticket.getId()).orElseThrow();
        assertThat(loaded.getParticipantId()).isNull();
        assertThat(loaded.getChannel()).isEqualTo(TicketChannel.PARTNER_API);
        assertThat(loaded.getStatus()).isEqualTo(TicketStatus.PENDING);
        assertThat(loaded.getCheckedInAt()).isNull();
    }

    @Test
    void jobDePagamentoIdaEVolta() {
        Event event = fixtures.publishedEvent(organizer.getId());
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        PaymentJob job = paymentJobs.save(PaymentJob.schedule(ticket.getId(), PaymentOutcome.DECLINE, PRECISE));
        assertThat(job.getId()).isPositive();
        tx.executeWithoutResult(s -> paymentJobs.findById(job.getId()).orElseThrow().markProcessed(PRECISE.plusSeconds(3)));

        PaymentJob loaded = paymentJobs.findById(job.getId()).orElseThrow();
        assertThat(loaded.getTicketId()).isEqualTo(ticket.getId());
        assertThat(loaded.getOutcome()).isEqualTo(PaymentOutcome.DECLINE);
        assertThat(loaded.getDueAt()).isEqualTo(PRECISE);
        assertThat(loaded.getProcessedAt()).isEqualTo(PRECISE.plusSeconds(3));
        assertThat(loaded.isProcessed()).isTrue();
        assertThat(jdbc.queryForObject("select outcome from payment_jobs where id = ?", String.class, job.getId()))
                .isEqualTo("DECLINE");
    }

    @Test
    void dynamicUpdateNaoSobrescreveOCheckedInAtGravadoPorOutraTransacao() {
        Event event = fixtures.publishedEvent(organizer.getId());
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        tx.executeWithoutResult(s -> {
            Ticket stale = tickets.findById(ticket.getId()).orElseThrow();
            assertThat(stale.getCheckedInAt()).isNull();
            // Outra transação (outra conexão) marca o check-in depois da carga.
            CompletableFuture.runAsync(() -> jdbc.update(
                    "update tickets set checked_in_at = ? where id = ?", java.sql.Timestamp.from(PRECISE), ticket.getId()))
                    .join();
            stale.refund();
            tickets.saveAndFlush(stale);
        });

        Map<String, Object> row = jdbc.queryForMap("select status, checked_in_at is not null as checked from tickets where id = ?",
                ticket.getId());
        assertThat(row).containsEntry("status", "REFUNDED").containsEntry("checked", true);
        assertThat(tickets.findById(ticket.getId()).orElseThrow().getCheckedInAt()).isEqualTo(PRECISE);
    }

    @Test
    void dynamicUpdateNoEventoGravaSoOQueMudou() {
        Event event = fixtures.publishedEvent(organizer.getId());
        tx.executeWithoutResult(s -> {
            Event stale = events.findById(event.getId()).orElseThrow();
            CompletableFuture.runAsync(() -> jdbc.update("update events set venue = 'Mudado por outro' where id = ?",
                    event.getId())).join();
            stale.edit(stale.getName(), stale.getStartsAt(), stale.getVenue(), 99, stale.getPriceCents());
            events.saveAndFlush(stale);
        });
        assertThat(jdbc.queryForObject("select venue || '|' || capacity from events where id = ?", String.class,
                event.getId())).isEqualTo("Mudado por outro|99");
    }
}
