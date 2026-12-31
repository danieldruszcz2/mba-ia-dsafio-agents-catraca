package br.com.catraca.domain;

import br.com.catraca.shared.Ids;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;

/** Apoio dos testes de esquema: linhas inseridas direto por SQL, respeitando as CHECK. */
final class DbRows {

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final JdbcTemplate jdbc;

    DbRows(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    long user(String role) {
        int n = SEQ.incrementAndGet();
        return jdbc.queryForObject(
                "insert into users (name, email, password_hash, role) values (?, ?, ?, ?) returning id",
                Long.class, "Conta " + n, "conta." + n + "@teste.catraca", "$2a$10$hash", role);
    }

    /** Evento no status pedido, com published_at e cancelled_at coerentes. */
    String event(long organizerId, String status) {
        String id = Ids.newEventId();
        jdbc.update("""
                insert into events (id, organizer_id, name, starts_at, venue, capacity, price_cents, status,
                                    published_at, cancelled_at)
                values (?, ?, 'Evento SQL', now() + interval '30 days', 'Local SQL', 5, 10000, ?,
                        case when ? = 'DRAFT' then null else now() end,
                        case when ? = 'CANCELLED' then now() else null end)
                """, id, organizerId, status, status, status);
        return id;
    }

    /** Ingresso de parceiro no status pedido (INSERT é aceito em qualquer status). */
    String ticket(String eventId, String status) {
        return ticket(eventId, status, false);
    }

    String ticket(String eventId, String status, boolean checkedIn) {
        String id = Ids.newTicketId();
        jdbc.update("""
                insert into tickets (id, event_id, code, status, price_cents, channel, participant_id,
                                     buyer_email, card_last4, checked_in_at, created_at)
                values (?, ?, ?, ?, 10000, 'PARTNER_API', null, 'contrato@example.com', '0001',
                        case when ? then now() - interval '1 hour' else null end, now())
                """, id, eventId, Ids.newTicketCode(), status, checkedIn);
        return id;
    }
}
