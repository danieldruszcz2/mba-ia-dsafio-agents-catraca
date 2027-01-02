package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketRepository;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.shared.Ids;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Edição de lotação × compra (R03, R05, R07; CA-F02-04): as duas pegam o lock do evento e ficam
 * serializadas. A "compra" é simulada como a F03 fará: findOnSaleForUpdate → availableSeats → insere
 * o ingresso, na mesma transação. Bloqueio verificado no pg_stat_activity, sem sleep fixo.
 */
class CapacityLockConcurrencyTest extends IntegrationTestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    EventService eventService;
    @Autowired
    EventCatalog catalog;
    @Autowired
    SeatService seats;
    @Autowired
    TicketRepository tickets;
    @Autowired
    PlatformTransactionManager transactionManager;

    private ExecutorService executor;
    private TransactionTemplate tx;
    private Long organizerId;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(8);
        tx = new TransactionTemplate(transactionManager);
        organizerId = testUsers.organizerA().id();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    @Test
    void compraSeguraOLockEAEdicaoEsperaEEnxergaONovoIngresso() throws Exception {
        Event event = fixtures.publishedEvent(organizerId, 5, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.PENDING); // ocupadas = 2
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        CompletableFuture<Boolean> purchase = CompletableFuture.supplyAsync(() -> tx.execute(s -> {
            boolean bought = purchaseUnderLock(event.getId());
            locked.countDown();
            await(release);
            return bought;
        }), executor);
        assertThat(locked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();

        // Edição para a lotação = ocupadas antigas (2): seria aceita antes da compra.
        CompletableFuture<Void> edit = CompletableFuture.runAsync(
                () -> eventService.update(organizerId, event.getId(), capacity(event, 2)), executor);

        waitUntilBlockedOnEventLock();
        assertThat(edit).isNotDone();

        release.countDown();
        assertThat(purchase.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        Throwable failure = failureOf(edit);

        assertThat(failure).isInstanceOfSatisfying(EventValidationException.class, e -> assertThat(e.violations())
                .containsExactly(new FieldViolation("capacity",
                        "A lotação não pode ficar menor que as vagas ocupadas (3).")));
        assertThat(capacityInDb(event.getId())).isEqualTo(5);
        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(3);
    }

    @Test
    void edicaoSeguraOLockEACompraEsperaEEnxergaANovaLotacao() throws Exception {
        Event event = fixtures.publishedEvent(organizerId, 3, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED); // ocupadas = 2, disponível = 1
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger capacitySeenByPurchase = new AtomicInteger(-1);

        CompletableFuture<Void> edit = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            eventService.update(organizerId, event.getId(), capacity(event, 2));
            locked.countDown();
            await(release);
        }), executor);
        assertThat(locked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Boolean> purchase = CompletableFuture.supplyAsync(() -> tx.execute(s -> {
            Event lockedEvent = catalog.findOnSaleForUpdate(event.getId()).orElseThrow();
            capacitySeenByPurchase.set(lockedEvent.getCapacity());
            return insertIfAvailable(lockedEvent);
        }), executor);

        waitUntilBlockedOnEventLock();
        assertThat(purchase).isNotDone();

        release.countDown();
        edit.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);

        assertThat(purchase.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).as("compra aceita").isFalse();
        assertThat(capacitySeenByPurchase.get()).isEqualTo(2);
        assertThat(capacityInDb(event.getId())).isEqualTo(2);
        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(2);
    }

    @Test
    void rodadasIntercaladasDeEdicoesECompraNuncaPassamDaLotacao() throws Exception {
        Random random = new Random(20270102L);
        for (int round = 0; round < 20; round++) {
            int initialCapacity = 3 + random.nextInt(4);
            Event event = fixtures.publishedEvent(organizerId, initialCapacity, 10000);
            for (int i = 0, n = random.nextInt(initialCapacity); i < n; i++) {
                fixtures.ticket(event.getId(), random.nextBoolean() ? TicketStatus.PENDING : TicketStatus.CONFIRMED);
            }
            CountDownLatch start = new CountDownLatch(1);
            List<CompletableFuture<?>> tasks = new ArrayList<>();
            AtomicReference<Throwable> unexpected = new AtomicReference<>();
            for (int i = 0; i < 5; i++) {
                tasks.add(CompletableFuture.runAsync(() -> {
                    await(start);
                    tx.executeWithoutResult(s -> purchaseUnderLock(event.getId()));
                }, executor));
            }
            for (int i = 0; i < 3; i++) {
                int newCapacity = 1 + random.nextInt(initialCapacity + 2);
                tasks.add(CompletableFuture.runAsync(() -> {
                    await(start);
                    try {
                        eventService.update(organizerId, event.getId(), capacity(event, newCapacity));
                    } catch (EventValidationException expected) {
                        // lotação abaixo das ocupadas naquele instante: rejeição correta de R03
                    } catch (RuntimeException e) {
                        unexpected.compareAndSet(null, e);
                    }
                }, executor));
            }
            start.countDown();
            CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new))
                    .get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);

            assertThat(unexpected.get()).as("rodada %d", round).isNull();
            int capacity = capacityInDb(event.getId());
            int occupied = seats.occupiedSeats(event.getId());
            assertThat(occupied).as("rodada %d: ocupadas %d, lotação %d", round, occupied, capacity)
                    .isLessThanOrEqualTo(capacity);
        }
    }

    // ---------------------------------------------------------------- apoio

    /** Compra simulada (F03.P1): lock → à venda? → vagas → ingresso pendente. Exige transação. */
    private boolean purchaseUnderLock(String eventId) {
        return catalog.findOnSaleForUpdate(eventId).map(this::insertIfAvailable).orElse(false);
    }

    private boolean insertIfAvailable(Event lockedEvent) {
        if (seats.availableSeats(lockedEvent) <= 0) {
            return false;
        }
        tickets.saveAndFlush(Ticket.pending(lockedEvent.getId(), Ids.newTicketCode(), lockedEvent.getPriceCents(),
                TicketChannel.PARTNER_API, null, "compra@teste.catraca", "0001", clock.instant()));
        return true;
    }

    private static EventForm capacity(Event event, int capacity) {
        EventForm form = EventForm.of(event);
        form.setCapacity(Integer.toString(capacity));
        return form;
    }

    private int capacityInDb(String eventId) {
        return jdbc.queryForObject("select capacity from events where id = ?", Integer.class, eventId);
    }

    private void waitUntilBlockedOnEventLock() throws InterruptedException {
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

    private static Throwable failureOf(CompletableFuture<?> future) throws InterruptedException {
        try {
            future.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (java.util.concurrent.TimeoutException e) {
            throw new AssertionError("tarefa não terminou", e);
        }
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
