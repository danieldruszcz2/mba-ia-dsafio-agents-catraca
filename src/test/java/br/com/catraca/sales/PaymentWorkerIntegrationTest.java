package br.com.catraca.sales;

import static br.com.catraca.sales.SalesTestData.APPROVE_FAST;
import static br.com.catraca.sales.SalesTestData.APPROVE_SLOW;
import static br.com.catraca.sales.SalesTestData.DECLINE_FAST;
import static br.com.catraca.sales.SalesTestData.DECLINE_SLOW;
import static br.com.catraca.sales.SalesTestData.OTHER_FINAL;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.PaymentOutcome;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PurchaseResult.Accepted;
import br.com.catraca.sales.PurchaseResult.SoldOut;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Worker do gateway (F03.P2) com o relógio parado no AdjustableClock: jobs nascem com dueAt no futuro
 * e são aplicados com processDueJobs(Instant), ou pelo worker agendado quando já vencidos. O resultado
 * só muda ingresso pendente (R08, CA-F03-10); recusa libera a vaga (R05, CA-F03-05).
 */
@ExtendWith(OutputCaptureExtension.class)
class PaymentWorkerIntegrationTest extends IntegrationTestBase {

    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    PaymentWorker worker;
    @Autowired
    PurchaseService purchaseService;
    @Autowired
    SeatService seats;
    @Autowired
    EventRepository events;

    private SalesTestData data;
    private CurrentUser organizer;
    private CurrentUser participant;
    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        data = new SalesTestData(jdbc);
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
        executor = Executors.newFixedThreadPool(4);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(30, TimeUnit.SECONDS);
    }

    @Test
    void appliesOnlyWhenDue() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        String approved = buy(event, APPROVE_FAST);
        String declined = buy(event, DECLINE_FAST);
        Instant approvedDue = data.dueAt(approved);
        Instant declinedDue = data.dueAt(declined);
        assertThat(approvedDue).isAfter(clock.instant());
        Instant first = approvedDue.isBefore(declinedDue) ? approvedDue : declinedDue;
        Instant last = approvedDue.isBefore(declinedDue) ? declinedDue : approvedDue;

        assertThat(worker.processDueJobs(first.minusMillis(1))).isZero();
        assertThat(data.status(approved)).isEqualTo(TicketStatus.PENDING);
        assertThat(data.status(declined)).isEqualTo(TicketStatus.PENDING);
        assertThat(data.processed(approved)).isFalse();

        assertThat(worker.processDueJobs(last)).isEqualTo(2);
        assertThat(data.status(approved)).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(declined)).isEqualTo(TicketStatus.DECLINED);
        assertThat(((Timestamp) data.jobRow(approved).get("processed_at")).toInstant()).isEqualTo(last);
        assertThat(worker.processDueJobs(last.plusSeconds(60))).isZero();
    }

    @Test
    void dueAtIsInclusiveAtTheExactInstant() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        String ticket = buy(event, APPROVE_FAST);
        Instant due = data.dueAt(ticket);
        assertThat(worker.processDueJobs(due.minusMillis(1))).isZero();
        assertThat(worker.processDueJobs(due)).isEqualTo(1);
        assertThat(data.status(ticket)).isEqualTo(TicketStatus.CONFIRMED);
    }

    @Test
    void approveConfirmsAndDeclineDeclines(CapturedOutput output) {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        Map<String, TicketStatus> expected = new LinkedHashMap<>();
        expected.put(buy(event, APPROVE_FAST), TicketStatus.CONFIRMED);
        expected.put(buy(event, DECLINE_FAST), TicketStatus.DECLINED);
        expected.put(buy(event, OTHER_FINAL), TicketStatus.DECLINED);
        expected.put(buy(event, "4000000000000000"), TicketStatus.DECLINED);
        expected.put(buy(event, APPROVE_SLOW), TicketStatus.CONFIRMED);
        expected.put(buy(event, DECLINE_SLOW), TicketStatus.DECLINED);

        assertThat(worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)))).isEqualTo(expected.size());

        expected.forEach((ticket, status) -> {
            assertThat(data.status(ticket)).as(ticket).isEqualTo(status);
            assertThat(data.processed(ticket)).as(ticket).isTrue();
            assertThat(output.getOut()).contains("Resposta do gateway aplicada: " + ticket + " PENDING -> " + status);
        });
    }

    @Test
    void slowCardsStayPendingUntilTheirLongDelay() {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        String fast = buy(event, APPROVE_FAST);
        String slow = buy(event, APPROVE_SLOW);
        String slowDecline = buy(event, DECLINE_SLOW);

        // Passado o maior atraso rápido, os lentos continuam pendentes.
        worker.processDueJobs(data.dueAt(fast));
        assertThat(data.status(fast)).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(slow)).isEqualTo(TicketStatus.PENDING);
        assertThat(data.status(slowDecline)).isEqualTo(TicketStatus.PENDING);

        worker.processDueJobs(data.dueAt(slow).isAfter(data.dueAt(slowDecline))
                ? data.dueAt(slow) : data.dueAt(slowDecline));
        assertThat(data.status(slow)).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(slowDecline)).isEqualTo(TicketStatus.DECLINED);
    }

    @Test
    void declineFreesSeat() {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        String declined = buy(event, DECLINE_FAST);
        assertThat(seats.availableSeats(reload(event))).isZero();
        assertThat(purchaseService.purchase(storefront(event, APPROVE_FAST))).isEqualTo(new SoldOut(event.getId()));

        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));

        assertThat(data.status(declined)).isEqualTo(TicketStatus.DECLINED);
        assertThat(seats.occupiedSeats(event.getId())).isZero();
        assertThat(seats.availableSeats(reload(event))).isEqualTo(1);
        assertThat(purchaseService.purchase(storefront(event, APPROVE_FAST))).isInstanceOf(Accepted.class);
        assertThat(seats.availableSeats(reload(event))).isZero();
    }

    @Test
    void onlyPendingIsUpdated(CapturedOutput output) {
        Event event = fixtures.publishedEvent(organizer.id(), 10, 10000);
        Instant due = clock.instant().plusSeconds(5);
        Map<String, TicketStatus> untouched = new LinkedHashMap<>();
        for (TicketStatus status : List.of(TicketStatus.CANCELLED, TicketStatus.REFUNDED, TicketStatus.DECLINED)) {
            Ticket ticket = fixtures.ticket(event.getId(), status);
            fixtures.paymentJob(ticket.getId(), PaymentOutcome.APPROVE, due);
            untouched.put(ticket.getId(), status);
        }
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.paymentJob(confirmed.getId(), PaymentOutcome.DECLINE, due);
        untouched.put(confirmed.getId(), TicketStatus.CONFIRMED);

        assertThat(worker.processDueJobs(due)).isEqualTo(4);

        untouched.forEach((ticket, status) -> {
            assertThat(data.status(ticket)).as(ticket).isEqualTo(status);
            assertThat(data.processed(ticket)).as("job de %s processado", ticket).isTrue();
            assertThat(output.getOut())
                    .contains("Resposta do gateway ignorada: " + ticket + " não está pendente (" + status + ")");
        });
        assertThat(output.getOut()).doesNotContain("Resposta do gateway aplicada");
        assertThat(worker.processDueJobs(due.plusSeconds(60))).isZero();
    }

    @Test
    void pendingCancelledBeforeTheResponseStaysCancelled() {
        // Simula o cancelamento (F07) antes da resposta tardia: PENDING -> CANCELLED pelo caminho do trigger.
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        String ticket = buy(event, APPROVE_SLOW);
        jdbc.update("update tickets set status = 'CANCELLED' where id = ? and status = 'PENDING'", ticket);

        assertThat(worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)))).isEqualTo(1);

        assertThat(data.status(ticket)).isEqualTo(TicketStatus.CANCELLED);
        assertThat(data.processed(ticket)).isTrue();
    }

    @Test
    void concurrentWorkersProcessEachJobOnce() throws Exception {
        Event event = fixtures.publishedEvent(organizer.id(), 60, 10000);
        Instant due = clock.instant().plusSeconds(10);
        Map<String, TicketStatus> expected = new LinkedHashMap<>();
        for (int i = 0; i < 50; i++) {
            Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.PENDING);
            PaymentOutcome outcome = i % 3 == 0 ? PaymentOutcome.DECLINE : PaymentOutcome.APPROVE;
            fixtures.paymentJob(ticket.getId(), outcome, due.minusMillis(i));
            expected.put(ticket.getId(),
                    outcome == PaymentOutcome.APPROVE ? TicketStatus.CONFIRMED : TicketStatus.DECLINED);
        }
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<Integer>> workers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            workers.add(CompletableFuture.supplyAsync(() -> {
                await(start);
                return worker.processDueJobs(due);
            }, executor));
        }
        start.countDown();

        int total = 0;
        for (CompletableFuture<Integer> w : workers) {
            total += w.get(60, TimeUnit.SECONDS);
        }

        assertThat(total).as("jobs processados pelas 4 threads").isEqualTo(50);
        assertThat(jdbc.queryForObject("select count(*) from payment_jobs where processed_at is null", Integer.class))
                .isZero();
        expected.forEach((ticket, status) -> assertThat(data.status(ticket)).as(ticket).isEqualTo(status));
    }

    @Test
    void overdueJobsAfterRestart() throws InterruptedException {
        // Job gravado antes de um "reinício" e já vencido: o worker agendado (relógio parado no
        // instante atual do teste) aplica no primeiro ciclo, sem ninguém chamar processDueJobs.
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        Ticket approve = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Ticket decline = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        fixtures.paymentJob(approve.getId(), PaymentOutcome.APPROVE, clock.instant().minus(Duration.ofMinutes(10)));
        fixtures.paymentJob(decline.getId(), PaymentOutcome.DECLINE, clock.instant());

        waitUntil(() -> data.processed(approve.getId()) && data.processed(decline.getId()));

        assertThat(data.status(approve.getId())).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(decline.getId())).isEqualTo(TicketStatus.DECLINED);
    }

    @Test
    void scheduledWorkerWaitsForTheClock() throws InterruptedException {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        String ticket = buy(event, APPROVE_FAST);

        Thread.sleep(700); // mais de 3 ciclos de 200 ms com o relógio parado antes do dueAt
        assertThat(data.status(ticket)).isEqualTo(TicketStatus.PENDING);
        assertThat(data.processed(ticket)).isFalse();

        clock.advance(Duration.ofMinutes(1));
        waitUntil(() -> data.processed(ticket));
        assertThat(data.status(ticket)).isEqualTo(TicketStatus.CONFIRMED);
    }

    // ---------------------------------------------------------------- apoio

    private String buy(Event event, String card) {
        PurchaseResult result = purchaseService.purchase(storefront(event, card));
        assertThat(result).isInstanceOf(Accepted.class);
        return ((Accepted) result).ticketId();
    }

    private PurchaseCommand storefront(Event event, String card) {
        return PurchaseCommand.storefront(event.getId(), participant.id(), participant.email(), card);
    }

    private Event reload(Event event) {
        return events.findById(event.getId()).orElseThrow();
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + POLL_TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condição não ficou verdadeira em " + POLL_TIMEOUT);
            }
            Thread.sleep(50);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout esperando a largada");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
