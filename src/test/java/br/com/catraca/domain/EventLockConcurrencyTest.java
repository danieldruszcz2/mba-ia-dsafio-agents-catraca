package br.com.catraca.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** findByIdForUpdate: a segunda transação espera o lock da primeira (visto no pg_stat_activity). */
class EventLockConcurrencyTest extends IntegrationTestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    @Autowired
    EventRepository events;
    @Autowired
    PlatformTransactionManager transactionManager;

    private ExecutorService executor;
    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(2);
        tx = new TransactionTemplate(transactionManager);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void segundaTransacaoEsperaOCommitDaPrimeira() throws Exception {
        long organizerId = new DbRows(jdbc).user("ORGANIZER");
        String eventId = fixtures.publishedEvent(organizerId).getId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicLong firstCommittedAt = new AtomicLong();
        AtomicLong secondAcquiredAt = new AtomicLong();

        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            assertThat(events.findByIdForUpdate(eventId)).isPresent();
            locked.countDown();
            await(release);
            firstCommittedAt.set(System.nanoTime());
        }), executor);
        assertThat(locked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            Event event = events.findByIdForUpdate(eventId).orElseThrow();
            secondAcquiredAt.set(System.nanoTime());
            event.edit("Editado sob lock", event.getStartsAt(), event.getVenue(), event.getCapacity(),
                    event.getPriceCents());
        }), executor);

        waitUntilBlockedOnLock();
        assertThat(second).isNotDone();

        release.countDown();
        first.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        second.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);

        assertThat(secondAcquiredAt.get()).isGreaterThan(firstCommittedAt.get());
        assertThat(jdbc.queryForObject("select name from events where id = ?", String.class, eventId))
                .isEqualTo("Editado sob lock");
    }

    @Test
    void semTransacaoLancaIllegalTransactionStateException() {
        assertThatThrownBy(() -> events.findByIdForUpdate("evt_qualquer1"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void eventoInexistenteDevolveVazio() {
        java.util.Optional<Event> found = tx.execute(s -> events.findByIdForUpdate("evt_naoexis"));
        assertThat(found).isEmpty();
    }

    private void waitUntilBlockedOnLock() throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("""
                    select count(*) from pg_stat_activity
                    where datname = current_database() and wait_event_type = 'Lock'
                      and query ilike '%from events%' and query ilike '%for%update%'
                    """, Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("a segunda transação não ficou esperando o lock do evento");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout esperando o sinal");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
