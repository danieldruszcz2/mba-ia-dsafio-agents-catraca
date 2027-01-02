package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.PaymentOutcome;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * Restrições da F01 de que a F03 depende (spec F03, seção 6). Se alguma faltar, é defeito da F01
 * a reportar, não a corrigir aqui.
 */
class SalesSchemaIntegrationTest extends IntegrationTestBase {

    private static final String CHECK_VIOLATION = "23514";

    private Long organizerId;

    @BeforeEach
    void setUp() {
        organizerId = testUsers.organizerA().id();
    }

    @Test
    void indiceUnicoNoCodigoDoIngresso() {
        assertThat(jdbc.queryForList("""
                select indexdef from pg_indexes
                where schemaname = 'public' and tablename = 'tickets' and indexdef ilike 'create unique index%(code)%'
                """, String.class)).hasSize(1);

        Event event = fixtures.publishedEvent(organizerId);
        Ticket first = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Throwable error = catchThrowable(() -> insertTicket(event.getId(), first.getCode()));
        assertThat(psql(error).getSQLState()).isEqualTo("23505");
        assertThat(psql(error).getServerErrorMessage().getConstraint()).isEqualTo("tickets_code_key");
    }

    @Test
    void chavesEstrangeirasDeIngressoEJob() {
        List<String> fks = jdbc.queryForList("""
                select tc.table_name || '.' || kcu.column_name || ' -> ' || ccu.table_name || '.' || ccu.column_name
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                join information_schema.constraint_column_usage ccu
                  on ccu.constraint_name = tc.constraint_name and ccu.table_schema = tc.table_schema
                where tc.constraint_type = 'FOREIGN KEY' and tc.table_schema = 'public'
                  and tc.table_name in ('tickets', 'payment_jobs')
                """, String.class);
        assertThat(fks).contains("tickets.event_id -> events.id", "payment_jobs.ticket_id -> tickets.id");

        assertThat(psql(catchThrowable(() -> insertTicket("evt_naoexis", "ZZZZZZZ2"))).getSQLState())
                .isEqualTo("23503");
        assertThat(psql(catchThrowable(() -> jdbc.update(
                "insert into payment_jobs (ticket_id, outcome, due_at) values ('tkt_naoexis', 'APPROVE', now())")))
                .getSQLState()).isEqualTo("23503");
    }

    @Test
    void triggerDeIngressoSoDeixaSairDePendenteUmaVez() {
        Event event = fixtures.publishedEvent(organizerId);
        // Permitidas: PENDING -> CONFIRMED | DECLINED | CANCELLED; CONFIRMED -> REFUNDED.
        for (TicketStatus to : List.of(TicketStatus.CONFIRMED, TicketStatus.DECLINED, TicketStatus.CANCELLED)) {
            String id = fixtures.ticket(event.getId(), TicketStatus.PENDING).getId();
            assertThat(setStatus(id, to)).as("PENDING -> %s", to).isEqualTo(1);
        }
        String confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED).getId();
        assertThat(setStatus(confirmed, TicketStatus.REFUNDED)).isEqualTo(1);

        // Recusadas: nada sai de DECLINED, CANCELLED, REFUNDED; CONFIRMED só vai para REFUNDED.
        for (TicketStatus from : List.of(TicketStatus.DECLINED, TicketStatus.CANCELLED, TicketStatus.REFUNDED)) {
            String id = fixtures.ticket(event.getId(), from).getId();
            for (TicketStatus to : TicketStatus.values()) {
                if (to != from) {
                    assertRejected(() -> setStatus(id, to), "tickets_status_transition");
                }
            }
        }
        String stillConfirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED).getId();
        for (TicketStatus to : List.of(TicketStatus.PENDING, TicketStatus.DECLINED, TicketStatus.CANCELLED)) {
            assertRejected(() -> setStatus(stillConfirmed, to), "tickets_status_transition");
        }
    }

    @Test
    void precoDoIngressoEImutavel() {
        Event event = fixtures.publishedEvent(organizerId, 5, 10000);
        String id = fixtures.ticket(event.getId(), TicketStatus.PENDING).getId();
        assertRejected(() -> jdbc.update("update tickets set price_cents = 15000 where id = ?", id),
                "tickets_price_immutable");
        assertThat(jdbc.queryForObject("select price_cents from tickets where id = ?", Long.class, id))
                .isEqualTo(10000L);
    }

    @Test
    void triggerDeEvento() {
        Event draft = fixtures.draftEvent(organizerId);
        assertRejected(() -> setEventStatus(draft.getId(), "CANCELLED"), "events_status_transition");
        assertThat(jdbc.update("update events set status = 'PUBLISHED', published_at = now() where id = ?",
                draft.getId())).isEqualTo(1);
        assertThat(setEventStatus(draft.getId(), "CANCELLED")).isEqualTo(1);
        assertRejected(() -> jdbc.update("update events set name = 'Outro' where id = ?", draft.getId()),
                "events_cancelled_frozen");
        assertRejected(() -> jdbc.update("update events set capacity = capacity where id = ?", draft.getId()),
                "events_cancelled_frozen");
    }

    @Test
    void umJobPorIngresso() {
        Event event = fixtures.publishedEvent(organizerId);
        String id = fixtures.ticket(event.getId(), TicketStatus.PENDING).getId();
        fixtures.paymentJob(id, PaymentOutcome.APPROVE, clock.instant().plusSeconds(60));
        Throwable error = catchThrowable(() -> fixtures.paymentJob(id, PaymentOutcome.DECLINE,
                clock.instant().plusSeconds(60)));
        assertThat(psql(error).getSQLState()).isEqualTo("23505");
    }

    // ---------------------------------------------------------------- apoio

    private int setStatus(String ticketId, TicketStatus to) {
        return jdbc.update("update tickets set status = ? where id = ?", to.name(), ticketId);
    }

    private int setEventStatus(String eventId, String status) {
        return jdbc.update("update events set status = ?, cancelled_at = now() where id = ?", status, eventId);
    }

    private void insertTicket(String eventId, String code) {
        jdbc.update("""
                insert into tickets (id, event_id, code, status, price_cents, channel, participant_id,
                                     buyer_email, card_last4, created_at)
                values (?, ?, ?, 'PENDING', 10000, 'PARTNER_API', null, 'schema@teste.catraca', '0001', now())
                """, br.com.catraca.shared.Ids.newTicketId(), eventId, code);
    }

    private static void assertRejected(ThrowingCallable call, String constraint) {
        Throwable error = catchThrowable(call);
        assertThat(error).as("esperava recusa por %s", constraint).isNotNull();
        PSQLException psql = psql(error);
        assertThat(psql.getSQLState()).isEqualTo(CHECK_VIOLATION);
        assertThat(psql.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
    }

    private static PSQLException psql(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof PSQLException psql) {
                return psql;
            }
            current = current.getCause();
        }
        throw new AssertionError("sem PSQLException na cadeia de " + error, error);
    }
}
