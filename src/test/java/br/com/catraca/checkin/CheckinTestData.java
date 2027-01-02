package br.com.catraca.checkin;

import br.com.catraca.domain.TicketStatus;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.postgresql.util.PSQLException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Apoio local dos testes da F05 (sem editar o testsupport da F01): cartões do gateway simulado,
 * compras pelo PurchaseService da F03 e leituras diretas do banco.
 */
final class CheckinTestData {

    static final String APPROVE_FAST = "4000000000000001";
    static final String DECLINE_FAST = "4000000000000002";
    static final String APPROVE_SLOW = "4000000000000003";
    static final String PARTNER_EMAIL = "parceiro@checkin.teste";

    private final JdbcTemplate jdbc;

    CheckinTestData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Compra aceita pelo serviço real da F03 (qualquer canal); falha o teste se não for Accepted. */
    static PurchaseResult.Accepted buy(PurchaseService purchases, PurchaseCommand command) {
        PurchaseResult result = purchases.purchase(command);
        if (!(result instanceof PurchaseResult.Accepted accepted)) {
            throw new AssertionError("compra não aceita: " + result);
        }
        return accepted;
    }

    TicketStatus status(String ticketId) {
        return TicketStatus.valueOf(jdbc.queryForObject("select status from tickets where id = ?", String.class,
                ticketId));
    }

    /** checked_in_at do ingresso, ou null. */
    Instant checkedInAt(String ticketId) {
        Timestamp at = jdbc.queryForObject("select checked_in_at from tickets where id = ?", Timestamp.class,
                ticketId);
        return at == null ? null : at.toInstant();
    }

    /** Linha inteira do ingresso (ordem das colunas preservada). */
    Map<String, Object> ticketRow(String ticketId) {
        return new LinkedHashMap<>(jdbc.queryForMap("select * from tickets where id = ?", ticketId));
    }

    /** Linha inteira do evento. */
    Map<String, Object> eventRow(String eventId) {
        return new LinkedHashMap<>(jdbc.queryForMap("select * from events where id = ?", eventId));
    }

    /** Ingressos com check-in em todo o banco. */
    int checkedInCount() {
        return jdbc.queryForObject("select count(*) from tickets where checked_in_at is not null", Integer.class);
    }

    /** O erro do PostgreSQL na cadeia de causas. */
    static PSQLException psql(Throwable error) {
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
