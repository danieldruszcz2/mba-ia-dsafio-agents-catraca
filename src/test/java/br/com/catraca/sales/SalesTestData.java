package br.com.catraca.sales;

import br.com.catraca.domain.TicketStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Apoio local dos testes da F03 (sem editar o testsupport da F01): cartões do gateway simulado e
 * leituras diretas do banco.
 */
final class SalesTestData {

    static final String APPROVE_FAST = "4000000000000001";
    static final String DECLINE_FAST = "4000000000000002";
    static final String APPROVE_SLOW = "4000000000000003";
    static final String DECLINE_SLOW = "4000000000000004";
    static final String OTHER_FINAL = "4000000000009999";

    static final String CODE_PATTERN = "^[A-HJ-NP-Z2-9]{8}$";
    static final String TICKET_ID_PATTERN = "^tkt_[a-z0-9]{8}$";

    private final JdbcTemplate jdbc;

    SalesTestData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    TicketStatus status(String ticketId) {
        return TicketStatus.valueOf(jdbc.queryForObject("select status from tickets where id = ?", String.class,
                ticketId));
    }

    Map<String, Object> ticketRow(String ticketId) {
        return jdbc.queryForMap("select * from tickets where id = ?", ticketId);
    }

    Map<String, Object> jobRow(String ticketId) {
        return jdbc.queryForMap("select * from payment_jobs where ticket_id = ?", ticketId);
    }

    Instant dueAt(String ticketId) {
        return jdbc.queryForObject("select due_at from payment_jobs where ticket_id = ?", java.sql.Timestamp.class,
                ticketId).toInstant();
    }

    boolean processed(String ticketId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select processed_at is not null from payment_jobs where ticket_id = ?", Boolean.class, ticketId));
    }

    int tickets() {
        return jdbc.queryForObject("select count(*) from tickets", Integer.class);
    }

    int tickets(String eventId) {
        return jdbc.queryForObject("select count(*) from tickets where event_id = ?", Integer.class, eventId);
    }

    int jobs() {
        return jdbc.queryForObject("select count(*) from payment_jobs", Integer.class);
    }

    /** Atraso escalado esperado (mesma conta do gateway). */
    static Duration scaled(long millis, double scale) {
        return Duration.ofMillis(Math.round(millis * scale));
    }
}
