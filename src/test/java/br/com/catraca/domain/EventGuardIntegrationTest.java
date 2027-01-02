package br.com.catraca.domain;

import static br.com.catraca.domain.PgErrors.assertRejected;
import static br.com.catraca.domain.PgErrors.message;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.IntegrationTestBase;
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

/** Trigger events_guard: tabela de transições da spec (seção 6.2), célula a célula. */
class EventGuardIntegrationTest extends IntegrationTestBase {

    @Autowired
    EventRepository events;
    @Autowired
    PlatformTransactionManager transactionManager;

    private DbRows rows;
    private long organizerId;

    @BeforeEach
    void setUp() {
        rows = new DbRows(jdbc);
        organizerId = rows.user("ORGANIZER");
    }

    @ParameterizedTest(name = "{0} -> {1}: {2}")
    @CsvSource({
            "DRAFT,     DRAFT,     aceita",
            "DRAFT,     PUBLISHED, aceita",
            "DRAFT,     CANCELLED, events_status_transition",
            "PUBLISHED, DRAFT,     events_status_transition",
            "PUBLISHED, PUBLISHED, aceita",
            "PUBLISHED, CANCELLED, aceita",
            "CANCELLED, DRAFT,     events_cancelled_frozen",
            "CANCELLED, PUBLISHED, events_cancelled_frozen",
            "CANCELLED, CANCELLED, events_cancelled_frozen"
    })
    void transicoesDeStatus(String from, String to, String expected) {
        String id = rows.event(organizerId, from);
        Runnable update = () -> jdbc.update("""
                update events set status = ?,
                       published_at = case when ? = 'DRAFT' then null else coalesce(published_at, now()) end,
                       cancelled_at = case when ? = 'CANCELLED' then coalesce(cancelled_at, now()) else null end
                where id = ?
                """, to, to, to, id);
        if (expected.equals("aceita")) {
            update.run();
            assertThat(status(id)).isEqualTo(to);
        } else {
            Throwable error = assertRejected(update::run, "23514", expected);
            assertThat(message(error)).isEqualTo(expected.equals("events_cancelled_frozen")
                    ? "events_cancelled_frozen: " + id
                    : "events_status_transition: " + from + " -> " + to);
            assertThat(status(id)).isEqualTo(from);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRAFT", "PUBLISHED"})
    void edicaoDeCadaCampoMantendoOStatusEAceita(String status) {
        String id = rows.event(organizerId, status);
        jdbc.update("update events set name = 'Novo nome' where id = ?", id);
        jdbc.update("update events set starts_at = starts_at + interval '1 day' where id = ?", id);
        jdbc.update("update events set venue = 'Novo local' where id = ?", id);
        jdbc.update("update events set capacity = 99 where id = ?", id);
        jdbc.update("update events set price_cents = 15000 where id = ?", id);
        assertThat(jdbc.queryForObject("select name || '|' || venue || '|' || capacity || '|' || price_cents || '|' || status "
                + "from events where id = ?", String.class, id)).isEqualTo("Novo nome|Novo local|99|15000|" + status);
    }

    @Test
    void updateSemMudancaEmPublicadoEAceito() {
        String id = rows.event(organizerId, "PUBLISHED");
        assertThat(jdbc.update("update events set status = 'PUBLISHED' where id = ?", id)).isEqualTo(1);
        assertThat(jdbc.update("update events set name = name where id = ?", id)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "name = 'Outro'",
            "starts_at = starts_at + interval '1 day'",
            "venue = 'Outro'",
            "capacity = capacity + 1",
            "price_cents = price_cents + 1",
            "status = 'PUBLISHED', cancelled_at = null",
            "status = 'DRAFT', published_at = null, cancelled_at = null",
            "published_at = now()",
            "cancelled_at = now()",
            "organizer_id = organizer_id",
            "name = name"
    })
    void eventoCanceladoRecusaQualquerUpdate(String assignment) {
        String id = rows.event(organizerId, "CANCELLED");
        Throwable error = assertRejected(() -> jdbc.update("update events set " + assignment + " where id = ?", id),
                "23514", "events_cancelled_frozen");
        assertThat(message(error)).isEqualTo("events_cancelled_frozen: " + id);
    }

    @Test
    void pelaJpaARecusaViraDataIntegrityViolationNoFlush() {
        String id = fixtures.publishedEvent(organizerId).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Throwable error = assertRejected(() -> tx.executeWithoutResult(s -> {
            Event stale = events.findById(id).orElseThrow();
            cancelElsewhere(id);
            stale.edit("Editado depois do cancelamento", stale.getStartsAt(), stale.getVenue(), 3, 100);
            events.saveAndFlush(stale);
        }), "23514", "events_cancelled_frozen");
        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select name from events where id = ?", String.class, id))
                .isEqualTo("Evento de teste");
    }

    @Test
    void pelaJpaARecusaViraDataIntegrityViolationNoCommit() {
        String id = fixtures.publishedEvent(organizerId).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Throwable error = assertRejected(() -> tx.executeWithoutResult(s -> {
            Event stale = events.findById(id).orElseThrow();
            cancelElsewhere(id);
            stale.edit("Editado depois do cancelamento", stale.getStartsAt(), stale.getVenue(), 3, 100);
        }), "23514", "events_cancelled_frozen");
        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void pelaJpaPublicarEventoCanceladoPorOutraTransacaoViraDataIntegrityViolation() {
        String id = fixtures.draftEvent(organizerId).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Throwable error = assertRejected(() -> tx.executeWithoutResult(s -> {
            Event stale = events.findById(id).orElseThrow();
            CompletableFuture.runAsync(() -> jdbc.update(
                    "update events set status = 'PUBLISHED', published_at = now() where id = ?", id)).join();
            CompletableFuture.runAsync(() -> jdbc.update(
                    "update events set status = 'CANCELLED', cancelled_at = now() where id = ?", id)).join();
            stale.publish(java.time.Instant.now());
            events.saveAndFlush(stale);
        }), "23514", "events_cancelled_frozen");
        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** Outra transação (outra conexão) cancela o evento depois da carga. */
    private void cancelElsewhere(String id) {
        CompletableFuture.runAsync(() -> jdbc.update(
                "update events set status = 'CANCELLED', cancelled_at = now() where id = ?", id)).join();
    }

    private String status(String id) {
        return jdbc.queryForObject("select status from events where id = ?", String.class, id);
    }
}
