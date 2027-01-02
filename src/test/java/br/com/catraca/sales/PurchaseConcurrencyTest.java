package br.com.catraca.sales;

import static br.com.catraca.sales.SalesTestData.APPROVE_FAST;
import static br.com.catraca.sales.SalesTestData.DECLINE_FAST;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PurchaseResult.Accepted;
import br.com.catraca.sales.PurchaseResult.SoldOut;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * R07 / CA-F03-07 contra o PostgreSQL real: 30 compras simultâneas num evento de lotação 5 resultam
 * em exatamente 5 aceitas e 25 esgotadas, e as vagas ocupadas nunca passam da lotação, nem durante a
 * rodada (amostrador em outra conexão). Inclui recusas liberando vagas durante a disputa, com o
 * worker do gateway rodando em paralelo.
 */
class PurchaseConcurrencyTest extends IntegrationTestBase {

    static final int ROUNDS = 5;
    static final int THREADS = 30;
    static final int CAPACITY = 5;
    static final Duration ROUND_TIMEOUT = Duration.ofSeconds(60);

    @Autowired
    PurchaseService purchaseService;
    @Autowired
    SeatService seats;
    @Autowired
    PaymentWorker worker;

    private ExecutorService executor;
    private SalesTestData data;
    private CurrentUser organizer;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(THREADS + 2);
        data = new SalesTestData(jdbc);
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(ROUND_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
    }

    @Test
    void trintaComprasSimultaneasEmLotacaoCincoPelaVitrine() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Event event = fixtures.publishedEvent(organizer.id(), CAPACITY, 5000);
            RoundResult result = runRound(event, i -> storefront(event));
            assertRound(round, event, result);
        }
    }

    @Test
    void canaisMisturadosDisputamAsMesmasVagas() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Event event = fixtures.publishedEvent(organizer.id(), CAPACITY, 5000);
            RoundResult result = runRound(event, i -> i % 2 == 0
                    ? storefront(event)
                    : PurchaseCommand.partner(event.getId(), "parceiro" + i + "@example.com", APPROVE_FAST));
            assertRound(round, event, result);
            int partnerTickets = jdbc.queryForObject(
                    "select count(*) from tickets where event_id = ? and channel = 'PARTNER_API'", Integer.class,
                    event.getId());
            int storefrontTickets = jdbc.queryForObject(
                    "select count(*) from tickets where event_id = ? and channel = 'STOREFRONT'", Integer.class,
                    event.getId());
            assertThat(partnerTickets + storefrontTickets).isEqualTo(CAPACITY);
        }
    }

    @Test
    void vagasJaOcupadasContamNaDisputa() throws Exception {
        Event event = fixtures.publishedEvent(organizer.id(), CAPACITY, 5000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);
        fixtures.ticket(event.getId(), TicketStatus.DECLINED); // não ocupa

        RoundResult result = runRound(event, i -> storefront(event));

        assertThat(result.accepted()).isEqualTo(CAPACITY - 2);
        assertThat(result.soldOut()).isEqualTo(THREADS - (CAPACITY - 2));
        assertThat(result.maxOccupied()).isLessThanOrEqualTo(CAPACITY);
        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(CAPACITY);
    }

    @Test
    void recusasComWorkerEmParaleloNuncaPassamDaLotacao() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Event event = fixtures.publishedEvent(organizer.id(), CAPACITY, 5000);
            AtomicBoolean running = new AtomicBoolean(true);
            AtomicInteger applied = new AtomicInteger();
            // "Gateway" respondendo durante a disputa: aplica qualquer job já gravado (instante futuro).
            CompletableFuture<Void> gateway = CompletableFuture.runAsync(() -> {
                while (running.get()) {
                    applied.addAndGet(worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1))));
                }
            }, executor);
            RoundResult result;
            try {
                result = runRound(event, i -> PurchaseCommand.storefront(event.getId(), participant.id(),
                        participant.email(), i % 2 == 0 ? APPROVE_FAST : DECLINE_FAST));
            } finally {
                running.set(false);
                gateway.get(ROUND_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            }
            applied.addAndGet(worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1))));

            int confirmed = countByStatus(event, TicketStatus.CONFIRMED);
            int declined = countByStatus(event, TicketStatus.DECLINED);
            System.out.printf("PurchaseConcurrencyTest recusas rodada %d (%s): aceitas=%d esgotadas=%d "
                            + "confirmadas=%d recusadas=%d máximo de ocupadas=%d (lotação %d)%n", round,
                    event.getId(), result.accepted(), result.soldOut(), confirmed, declined, result.maxOccupied(),
                    CAPACITY);
            assertThat(result.other()).as("rodada %d: outros resultados", round).isEmpty();
            assertThat(result.accepted() + result.soldOut()).isEqualTo(THREADS);
            assertThat(result.accepted()).as("rodada %d: aceitas", round).isGreaterThanOrEqualTo(CAPACITY);
            assertThat(result.maxOccupied()).as("rodada %d: máximo de ocupadas", round)
                    .isLessThanOrEqualTo(CAPACITY);
            assertThat(data.tickets(event.getId())).isEqualTo(result.accepted());
            assertThat(applied.get()).as("rodada %d: respostas aplicadas", round).isEqualTo(result.accepted());
            assertThat(countByStatus(event, TicketStatus.PENDING)).isZero();
            assertThat(confirmed + declined).isEqualTo(result.accepted());
            assertThat(confirmed).as("rodada %d: confirmadas", round).isLessThanOrEqualTo(CAPACITY);
        }
    }

    // ---------------------------------------------------------------- apoio

    private int countByStatus(Event event, TicketStatus status) {
        return jdbc.queryForObject("select count(*) from tickets where event_id = ? and status = ?", Integer.class,
                event.getId(), status.name());
    }

    private PurchaseCommand storefront(Event event) {
        return PurchaseCommand.storefront(event.getId(), participant.id(), participant.email(), APPROVE_FAST);
    }

    private void assertRound(int round, Event event, RoundResult result) {
        System.out.printf("PurchaseConcurrencyTest rodada %d (%s): aceitas=%d esgotadas=%d outros=%d "
                        + "máximo de ocupadas=%d (lotação %d)%n", round, event.getId(), result.accepted(),
                result.soldOut(), result.other().size(), result.maxOccupied(), CAPACITY);
        assertThat(result.accepted()).as("rodada %d: aceitas", round).isEqualTo(CAPACITY);
        assertThat(result.soldOut()).as("rodada %d: esgotadas", round).isEqualTo(THREADS - CAPACITY);
        assertThat(result.other()).as("rodada %d: outros resultados", round).isEmpty();
        assertThat(result.maxOccupied()).as("rodada %d: máximo de ocupadas durante a rodada", round)
                .isLessThanOrEqualTo(CAPACITY);
        assertThat(data.tickets(event.getId())).as("rodada %d: ingressos no banco", round).isEqualTo(CAPACITY);
        assertThat(seats.occupiedSeats(event.getId())).as("rodada %d: ocupadas", round).isEqualTo(CAPACITY);
        assertThat(jdbc.queryForObject("select count(distinct code) from tickets where event_id = ?", Integer.class,
                event.getId())).as("rodada %d: códigos distintos", round).isEqualTo(CAPACITY);
        assertThat(jdbc.queryForObject(
                "select count(*) from payment_jobs j join tickets t on t.id = j.ticket_id where t.event_id = ?",
                Integer.class, event.getId())).as("rodada %d: jobs", round).isEqualTo(CAPACITY);
    }

    /** Dispara THREADS compras liberadas juntas por um CountDownLatch, com um amostrador de ocupadas. */
    private RoundResult runRound(Event event, IntFunction<PurchaseCommand> commandFor) throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicInteger maxOccupied = new AtomicInteger();
        AtomicInteger samples = new AtomicInteger();

        CompletableFuture<Void> sampler = CompletableFuture.runAsync(() -> {
            while (sampling.get()) {
                int occupied = seats.occupiedSeats(event.getId());
                maxOccupied.accumulateAndGet(occupied, Math::max);
                samples.incrementAndGet();
            }
        }, executor);

        List<CompletableFuture<PurchaseResult>> purchases = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            PurchaseCommand command = commandFor.apply(i);
            purchases.add(CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                await(start);
                return purchaseService.purchase(command);
            }, executor));
        }
        assertThat(ready.await(ROUND_TIMEOUT.toSeconds(), TimeUnit.SECONDS)).as("threads prontas").isTrue();
        start.countDown();
        try {
            CompletableFuture.allOf(purchases.toArray(CompletableFuture[]::new))
                    .get(ROUND_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            sampling.set(false);
            sampler.get(ROUND_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }
        maxOccupied.accumulateAndGet(seats.occupiedSeats(event.getId()), Math::max);

        int accepted = 0;
        int soldOut = 0;
        List<PurchaseResult> other = new ArrayList<>();
        for (CompletableFuture<PurchaseResult> purchase : purchases) {
            PurchaseResult result = purchase.get();
            if (result instanceof Accepted) {
                accepted++;
            } else if (result instanceof SoldOut) {
                soldOut++;
            } else {
                other.add(result);
            }
        }
        assertThat(samples.get()).as("amostras de ocupadas").isPositive();
        return new RoundResult(accepted, soldOut, other, maxOccupied.get());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(ROUND_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout esperando a largada");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    record RoundResult(int accepted, int soldOut, List<PurchaseResult> other, int maxOccupied) {
    }
}
