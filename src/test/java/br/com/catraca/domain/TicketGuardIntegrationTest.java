package br.com.catraca.domain;

import static br.com.catraca.domain.PgErrors.assertRejected;
import static br.com.catraca.domain.PgErrors.message;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.IntegrationTestBase;
import java.sql.Timestamp;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Trigger tickets_guard: tabela de transições da spec (seção 6.2), célula a célula, preço e check-in. */
class TicketGuardIntegrationTest extends IntegrationTestBase {

    @Autowired
    TicketRepository tickets;
    @Autowired
    PlatformTransactionManager transactionManager;

    private DbRows rows;
    private String eventId;

    @BeforeEach
    void setUp() {
        rows = new DbRows(jdbc);
        eventId = rows.event(rows.user("ORGANIZER"), "PUBLISHED");
    }

    @ParameterizedTest(name = "{0} -> {1}: {2}")
    @CsvSource({
            "PENDING,   PENDING,   aceita",
            "PENDING,   CONFIRMED, aceita",
            "PENDING,   DECLINED,  aceita",
            "PENDING,   CANCELLED, aceita",
            "PENDING,   REFUNDED,  recusa",
            "CONFIRMED, PENDING,   recusa",
            "CONFIRMED, CONFIRMED, aceita",
            "CONFIRMED, DECLINED,  recusa",
            "CONFIRMED, CANCELLED, recusa",
            "CONFIRMED, REFUNDED,  aceita",
            "DECLINED,  PENDING,   recusa",
            "DECLINED,  CONFIRMED, recusa",
            "DECLINED,  DECLINED,  aceita",
            "DECLINED,  CANCELLED, recusa",
            "DECLINED,  REFUNDED,  recusa",
            "CANCELLED, PENDING,   recusa",
            "CANCELLED, CONFIRMED, recusa",
            "CANCELLED, DECLINED,  recusa",
            "CANCELLED, CANCELLED, aceita",
            "CANCELLED, REFUNDED,  recusa",
            "REFUNDED,  PENDING,   recusa",
            "REFUNDED,  CONFIRMED, recusa",
            "REFUNDED,  DECLINED,  recusa",
            "REFUNDED,  CANCELLED, recusa",
            "REFUNDED,  REFUNDED,  aceita"
    })
    void transicoesDeStatus(String from, String to, String expected) {
        String id = rows.ticket(eventId, from);
        Runnable update = () -> jdbc.update("update tickets set status = ? where id = ?", to, id);
        if (expected.equals("aceita")) {
            update.run();
            assertThat(status(id)).isEqualTo(to);
        } else {
            Throwable error = assertRejected(update::run, "23514", "tickets_status_transition");
            assertThat(message(error)).isEqualTo("tickets_status_transition: " + from + " -> " + to);
            assertThat(status(id)).isEqualTo(from);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "CONFIRMED", "DECLINED", "CANCELLED", "REFUNDED"})
    void precoImutavelEmQualquerStatus(String status) {
        String id = rows.ticket(eventId, status);
        Throwable error = assertRejected(() -> jdbc.update("update tickets set price_cents = 1 where id = ?", id),
                "23514", "tickets_price_immutable");
        assertThat(message(error)).isEqualTo("tickets_price_immutable: 10000 -> 1");
        assertThat(jdbc.update("update tickets set price_cents = 10000 where id = ?", id)).isEqualTo(1);
        assertThat(price(id)).isEqualTo(10000);
    }

    @Test
    void precoImutavelMesmoJuntoComTransicaoValida() {
        String id = rows.ticket(eventId, "PENDING");
        assertRejected(() -> jdbc.update("update tickets set status = 'CONFIRMED', price_cents = 20000 where id = ?", id),
                "23514", "tickets_price_immutable");
        assertThat(status(id)).isEqualTo("PENDING");
    }

    @Test
    void checkInEmConfirmadoEAceito() {
        String id = rows.ticket(eventId, "CONFIRMED");
        assertThat(jdbc.update("update tickets set checked_in_at = now() where id = ?", id)).isEqualTo(1);
        assertThat(checkedInAt(id)).isNotNull();
        assertThat(status(id)).isEqualTo("CONFIRMED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DECLINED", "CANCELLED", "REFUNDED"})
    void checkInForaDeConfirmadoERecusado(String status) {
        String id = rows.ticket(eventId, status);
        Throwable error = assertRejected(() -> jdbc.update("update tickets set checked_in_at = now() where id = ?", id),
                "23514", "tickets_checkin_requires_confirmed");
        assertThat(message(error)).isEqualTo("tickets_checkin_requires_confirmed: " + status);
        assertThat(checkedInAt(id)).isNull();
    }

    @Test
    void checkInJuntoComConfirmacaoOuEstornoERecusado() {
        String pending = rows.ticket(eventId, "PENDING");
        assertRejected(() -> jdbc.update(
                "update tickets set status = 'CONFIRMED', checked_in_at = now() where id = ?", pending),
                "23514", "tickets_checkin_requires_confirmed");
        String confirmed = rows.ticket(eventId, "CONFIRMED");
        assertRejected(() -> jdbc.update(
                "update tickets set status = 'REFUNDED', checked_in_at = now() where id = ?", confirmed),
                "23514", "tickets_checkin_requires_confirmed");
    }

    @Test
    void checkInSoUmaVez() {
        String id = rows.ticket(eventId, "CONFIRMED");
        jdbc.update("update tickets set checked_in_at = now() where id = ?", id);
        Timestamp first = checkedInAt(id);

        Throwable error = assertRejected(() -> jdbc.update(
                "update tickets set checked_in_at = now() + interval '1 minute' where id = ?", id),
                "23514", "tickets_checkin_once");
        assertThat(message(error)).isEqualTo("tickets_checkin_once: " + id);
        assertRejected(() -> jdbc.update("update tickets set checked_in_at = null where id = ?", id),
                "23514", "tickets_checkin_once");

        assertThat(jdbc.update("update tickets set checked_in_at = checked_in_at where id = ?", id)).isEqualTo(1);
        assertThat(jdbc.update("update tickets set status = 'CONFIRMED' where id = ?", id)).isEqualTo(1);
        assertThat(checkedInAt(id)).isEqualTo(first);
    }

    @Test
    void estornoDeIngressoComCheckInEAceitoEMantemOCheckedInAt() {
        String id = rows.ticket(eventId, "CONFIRMED");
        jdbc.update("update tickets set checked_in_at = now() - interval '2 hours' where id = ?", id);
        Timestamp checkedIn = checkedInAt(id);

        assertThat(jdbc.update("update tickets set status = 'REFUNDED' where id = ?", id)).isEqualTo(1);

        assertThat(status(id)).isEqualTo("REFUNDED");
        assertThat(checkedInAt(id)).isEqualTo(checkedIn);
        assertRejected(() -> jdbc.update("update tickets set checked_in_at = null where id = ?", id),
                "23514", "tickets_checkin_once");
        assertThat(jdbc.update("update tickets set status = 'REFUNDED' where id = ?", id)).isEqualTo(1);
    }

    @Test
    void ingressoEstornadoInseridoComCheckInMantemOValor() {
        String id = rows.ticket(eventId, "REFUNDED", true);
        assertThat(checkedInAt(id)).isNotNull();
        assertRejected(() -> jdbc.update("update tickets set checked_in_at = now() where id = ?", id),
                "23514", "tickets_checkin_once");
    }

    @Test
    void pelaJpaTransicaoProibidaViraDataIntegrityViolation() {
        String id = fixtures.ticket(eventId, br.com.catraca.domain.TicketStatus.PENDING).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Throwable error = assertRejected(() -> tx.executeWithoutResult(s -> {
            Ticket stale = tickets.findById(id).orElseThrow();
            // O gateway recusou em outra transação depois da carga.
            CompletableFuture.runAsync(() -> jdbc.update("update tickets set status = 'DECLINED' where id = ?", id)).join();
            stale.confirm();
            tickets.saveAndFlush(stale);
        }), "23514", "tickets_status_transition");
        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(message(error)).isEqualTo("tickets_status_transition: DECLINED -> CONFIRMED");
        assertThat(status(id)).isEqualTo("DECLINED");
    }

    @Test
    void pelaJpaSegundoCheckInViraDataIntegrityViolationNoCommit() {
        String id = fixtures.ticket(eventId, br.com.catraca.domain.TicketStatus.CONFIRMED).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Throwable error = assertRejected(() -> tx.executeWithoutResult(s -> {
            Ticket stale = tickets.findById(id).orElseThrow();
            CompletableFuture.runAsync(() -> jdbc.update("update tickets set checked_in_at = now() where id = ?", id))
                    .join();
            stale.checkIn(java.time.Instant.now());
        }), "23514", "tickets_checkin_once");
        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
    }

    private String status(String id) {
        return jdbc.queryForObject("select status from tickets where id = ?", String.class, id);
    }

    private long price(String id) {
        return jdbc.queryForObject("select price_cents from tickets where id = ?", Long.class, id);
    }

    private Timestamp checkedInAt(String id) {
        return jdbc.queryForObject("select checked_in_at from tickets where id = ?", Timestamp.class, id);
    }
}
