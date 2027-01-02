package br.com.catraca.sales;

import static br.com.catraca.sales.SalesTestData.APPROVE_FAST;
import static br.com.catraca.sales.SalesTestData.APPROVE_SLOW;
import static br.com.catraca.sales.SalesTestData.CODE_PATTERN;
import static br.com.catraca.sales.SalesTestData.DECLINE_SLOW;
import static br.com.catraca.sales.SalesTestData.TICKET_ID_PATTERN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.PaymentJobRepository;
import br.com.catraca.domain.TicketRepository;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventCatalog;
import br.com.catraca.events.EventData;
import br.com.catraca.events.EventService;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PurchaseResult.Accepted;
import br.com.catraca.sales.PurchaseResult.EventNotAvailable;
import br.com.catraca.sales.PurchaseResult.InvalidRequest;
import br.com.catraca.sales.PurchaseResult.InvalidRequest.Field;
import br.com.catraca.sales.PurchaseResult.SoldOut;
import br.com.catraca.shared.Ids;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Serviço de compra (F03.P1) contra o PostgreSQL real: ordem InvalidRequest → EventNotAvailable →
 * SoldOut → Accepted, ingresso pendente com job agendado, preço vigente, código único e canais.
 */
@ExtendWith(OutputCaptureExtension.class)
class PurchaseServiceIntegrationTest extends IntegrationTestBase {

    private static final List<String> INVALID_CARDS = Arrays.asList("400000000000001", "40000000000000011",
            "400000000000000A", "4000 0000 0000 0001", "", null);

    @Autowired
    PurchaseService purchaseService;
    @Autowired
    EventService eventService;
    @Autowired
    SeatService seats;
    @Autowired
    GatewayProperties gatewayProperties;
    @Autowired
    PurchaseValidator validator;
    @Autowired
    EventCatalog catalog;
    @Autowired
    EventRepository events;
    @Autowired
    PaymentGateway gateway;
    @Autowired
    TicketRepository tickets;
    @Autowired
    SalesTicketRepository salesTickets;
    @Autowired
    PaymentJobRepository paymentJobs;
    @Autowired
    PlatformTransactionManager transactionManager;

    private SalesTestData data;
    private CurrentUser organizer;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        data = new SalesTestData(jdbc);
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
    }

    @Test
    void acceptedIsPendingAndOccupiesSeat() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 12345);

        PurchaseResult result = purchaseService.purchase(storefront(event, APPROVE_FAST));

        Accepted accepted = accepted(result);
        assertThat(accepted.status()).isEqualTo(TicketStatus.PENDING);
        assertThat(accepted.eventId()).isEqualTo(event.getId());
        assertThat(accepted.priceCents()).isEqualTo(12345);
        assertThat(accepted.ticketId()).matches(TICKET_ID_PATTERN);
        assertThat(accepted.code()).matches(CODE_PATTERN);

        Map<String, Object> row = data.ticketRow(accepted.ticketId());
        assertThat(row).containsEntry("status", "PENDING").containsEntry("event_id", event.getId())
                .containsEntry("code", accepted.code()).containsEntry("price_cents", 12345L)
                .containsEntry("channel", "STOREFRONT").containsEntry("participant_id", participant.id())
                .containsEntry("buyer_email", participant.email()).containsEntry("card_last4", "0001")
                .containsEntry("checked_in_at", null);
        assertThat(((Timestamp) row.get("created_at")).toInstant()).isEqualTo(clock.instant());

        Map<String, Object> job = data.jobRow(accepted.ticketId());
        assertThat(job).containsEntry("outcome", "APPROVE").containsEntry("processed_at", null);
        assertThat(data.dueAt(accepted.ticketId())).isBetween(
                clock.instant().plus(scaled(2_000)), clock.instant().plus(scaled(4_000)));

        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(1);
        assertThat(seats.availableSeats(events.findById(event.getId()).orElseThrow())).isEqualTo(2);
    }

    @Test
    void slowCardsScheduleTheLongDelay() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        Accepted approve = accepted(purchaseService.purchase(storefront(event, APPROVE_SLOW)));
        Accepted decline = accepted(purchaseService.purchase(partner(event, "api@example.com", DECLINE_SLOW)));

        assertThat(data.jobRow(approve.ticketId())).containsEntry("outcome", "APPROVE");
        assertThat(data.jobRow(decline.ticketId())).containsEntry("outcome", "DECLINE");
        for (Accepted a : List.of(approve, decline)) {
            assertThat(data.dueAt(a.ticketId())).isBetween(
                    clock.instant().plus(scaled(31_000)), clock.instant().plus(scaled(38_000)));
            assertThat(data.status(a.ticketId())).isEqualTo(TicketStatus.PENDING);
        }
        assertThat(data.ticketRow(decline.ticketId())).containsEntry("card_last4", "0004");
    }

    @Test
    void invalidCardCreatesNothing() {
        Event onSale = fixtures.publishedEvent(organizer.id(), 5, 10000);
        Event soldOut = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(soldOut.getId(), TicketStatus.CONFIRMED);
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);
        Event draft = fixtures.draftEvent(organizer.id());
        int ticketsBefore = data.tickets();

        List<String> eventIds = Arrays.asList(onSale.getId(), soldOut.getId(), cancelled.getId(), draft.getId(),
                "evt_naoexis", null, " ");
        for (String eventId : eventIds) {
            for (String card : INVALID_CARDS) {
                PurchaseResult storefront = purchaseService.purchase(
                        PurchaseCommand.storefront(eventId, participant.id(), participant.email(), card));
                assertThat(storefront).as("evento %s, cartão [%s]", eventId, card)
                        .isEqualTo(new InvalidRequest(Set.of(Field.CARD_NUMBER)));
                PurchaseResult api = purchaseService.purchase(PurchaseCommand.partner(eventId, "api@example.com",
                        card));
                assertThat(api).as("API: evento %s, cartão [%s]", eventId, card)
                        .isEqualTo(new InvalidRequest(Set.of(Field.CARD_NUMBER)));
            }
        }
        assertThat(data.tickets()).isEqualTo(ticketsBefore);
        assertThat(data.jobs()).isZero();
        assertThat(seats.occupiedSeats(onSale.getId())).isZero();
    }

    @Test
    void invalidEmailIsInvalidRequestBeforeTheEvent() {
        Event soldOut = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(soldOut.getId(), TicketStatus.PENDING);

        assertThat(purchaseService.purchase(PurchaseCommand.partner(soldOut.getId(), "sem-arroba", APPROVE_FAST)))
                .isEqualTo(new InvalidRequest(Set.of(Field.BUYER_EMAIL)));
        assertThat(purchaseService.purchase(PurchaseCommand.partner("evt_naoexis", null, APPROVE_FAST)))
                .isEqualTo(new InvalidRequest(Set.of(Field.BUYER_EMAIL)));
        assertThat(purchaseService.purchase(PurchaseCommand.partner(null, " ", "123")))
                .isEqualTo(new InvalidRequest(Set.of(Field.BUYER_EMAIL, Field.CARD_NUMBER)));
        assertThat(data.tickets(soldOut.getId())).isEqualTo(1);
        assertThat(data.jobs()).isZero();
    }

    @Test
    void invalidRequestDoesNotWaitForTheEventLock() throws Exception {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        ExecutorService executor = Executors.newFixedThreadPool(3);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            events.findByIdForUpdate(event.getId()).orElseThrow();
            locked.countDown();
            await(release);
        }), executor);
        try {
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
            // Com o evento travado por outra transação, a validação e o eventId em branco respondem na hora.
            CompletableFuture<PurchaseResult> invalid = CompletableFuture.supplyAsync(
                    () -> purchaseService.purchase(storefront(event, "123")), executor);
            CompletableFuture<PurchaseResult> blank = CompletableFuture.supplyAsync(
                    () -> purchaseService.purchase(PurchaseCommand.storefront(" ", participant.id(),
                            participant.email(), APPROVE_FAST)), executor);
            assertThat(invalid.get(10, TimeUnit.SECONDS)).isInstanceOf(InvalidRequest.class);
            assertThat(blank.get(10, TimeUnit.SECONDS)).isInstanceOf(EventNotAvailable.class);
        } finally {
            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
            executor.shutdownNow();
        }
    }

    @Test
    void draftOrCancelledIsNotAvailable() {
        Event draft = fixtures.draftEvent(organizer.id());
        Event cancelled = fixtures.cancelledEvent(organizer.id(), 5, 10000);

        for (String eventId : Arrays.asList(draft.getId(), cancelled.getId(), "evt_naoexis", "", "   ", null)) {
            assertThat(purchaseService.purchase(PurchaseCommand.storefront(eventId, participant.id(),
                    participant.email(), APPROVE_FAST))).as("vitrine %s", eventId)
                    .isEqualTo(new EventNotAvailable(eventId));
            assertThat(purchaseService.purchase(PurchaseCommand.partner(eventId, "api@example.com", APPROVE_FAST)))
                    .as("API %s", eventId).isEqualTo(new EventNotAvailable(eventId));
        }
        assertThat(data.tickets()).isZero();
        assertThat(data.jobs()).isZero();
    }

    @Test
    void cancelledEventWithSeatsIsNotAvailableEvenWhenSoldOut() {
        // A disponibilidade (ordem 2) vem antes da lotação (ordem 3).
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.cancel(event.getId());
        assertThat(purchaseService.purchase(storefront(event, APPROVE_FAST)))
                .isEqualTo(new EventNotAvailable(event.getId()));
    }

    @Test
    void soldOutWhenNoSeat() {
        Event event = fixtures.publishedEvent(organizer.id(), 3, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.DECLINED); // não ocupa vaga
        fixtures.ticket(event.getId(), TicketStatus.PENDING);

        Accepted last = accepted(purchaseService.purchase(storefront(event, APPROVE_FAST)));
        assertThat(last.eventId()).isEqualTo(event.getId());

        assertThat(purchaseService.purchase(storefront(event, APPROVE_FAST))).isEqualTo(new SoldOut(event.getId()));
        assertThat(purchaseService.purchase(partner(event, "api@example.com", APPROVE_FAST)))
                .isEqualTo(new SoldOut(event.getId()));
        assertThat(data.tickets(event.getId())).isEqualTo(4);
        assertThat(data.jobs()).isEqualTo(1);
        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(3);
    }

    @Test
    void recordsCurrentPrice() {
        Event event = eventService.create(organizer.id(), new EventData("Preço vigente",
                clock.instant().plus(Duration.ofDays(10)), "Bar", 5, 10000));
        eventService.publish(organizer.id(), event.getId());

        Accepted before = accepted(purchaseService.purchase(storefront(event, APPROVE_FAST)));
        eventService.update(organizer.id(), event.getId(), new EventData("Preço vigente",
                clock.instant().plus(Duration.ofDays(10)), "Bar", 5, 15000));
        Accepted after = accepted(purchaseService.purchase(partner(event, "api@example.com", APPROVE_FAST)));

        assertThat(before.priceCents()).isEqualTo(10000);
        assertThat(after.priceCents()).isEqualTo(15000);
        assertThat(data.ticketRow(before.ticketId())).containsEntry("price_cents", 10000L);
        assertThat(data.ticketRow(after.ticketId())).containsEntry("price_cents", 15000L);
    }

    @Test
    void codeFromSharedIds() {
        Event event = fixtures.publishedEvent(organizer.id(), 30, 10000);
        Set<String> codes = new HashSet<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 30; i++) {
            Accepted accepted = accepted(purchaseService.purchase(i % 2 == 0
                    ? storefront(event, APPROVE_FAST) : partner(event, "api@example.com", APPROVE_FAST)));
            assertThat(accepted.code()).matches(CODE_PATTERN).hasSize(Ids.TICKET_CODE_LENGTH);
            assertThat(accepted.ticketId()).matches(TICKET_ID_PATTERN);
            codes.add(accepted.code());
            ids.add(accepted.ticketId());
        }
        assertThat(codes).hasSize(30);
        assertThat(ids).hasSize(30);
        assertThat(jdbc.queryForObject("select count(distinct code) from tickets", Integer.class)).isEqualTo(30);
    }

    @Test
    void codeCollisionRetries() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        String existing = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED).getCode();
        String fresh = freshCode();
        AtomicInteger calls = new AtomicInteger();
        Deque<String> sequence = new ArrayDeque<>(List.of(existing, existing, existing, existing, fresh));
        PurchaseService service = serviceWithCodes(() -> {
            calls.incrementAndGet();
            return sequence.removeFirst();
        });

        Accepted accepted = accepted(inTx(service, storefront(event, APPROVE_FAST)));

        assertThat(accepted.code()).isEqualTo(fresh);
        assertThat(calls.get()).isEqualTo(5);
        assertThat(data.ticketRow(accepted.ticketId())).containsEntry("code", fresh);
    }

    @Test
    void fiveCollisionsThrowAndSaveNothing() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        String existing = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED).getCode();
        AtomicInteger calls = new AtomicInteger();
        PurchaseService service = serviceWithCodes(() -> {
            calls.incrementAndGet();
            return existing;
        });

        assertThatThrownBy(() -> inTx(service, storefront(event, APPROVE_FAST)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(calls.get()).isEqualTo(PurchaseService.MAX_CODE_ATTEMPTS);
        assertThat(data.tickets(event.getId())).isEqualTo(1);
        assertThat(data.jobs()).isZero();
    }

    @Test
    void partnerHasNoParticipant() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        // Mesmo com o e-mail de uma conta, a compra da API não fica vinculada a ela (CA-F04-06).
        Accepted accepted = accepted(purchaseService.purchase(partner(event, participant.email(), APPROVE_FAST)));

        assertThat(data.ticketRow(accepted.ticketId())).containsEntry("channel", "PARTNER_API")
                .containsEntry("participant_id", null).containsEntry("buyer_email", participant.email());
        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(1);
    }

    @Test
    void buyerEmailIsStoredAsGiven() {
        Event event = fixtures.publishedEvent(organizer.id(), 5, 10000);
        Accepted accepted = accepted(purchaseService.purchase(partner(event, "Ana.Silva@Example.COM", APPROVE_FAST)));
        assertThat(data.ticketRow(accepted.ticketId())).containsEntry("buyer_email", "Ana.Silva@Example.COM");
    }

    @Test
    void fullCardNumberNeverLogged(CapturedOutput output) {
        Event event = fixtures.publishedEvent(organizer.id(), 1, 10000);
        String card = "4000123456780001";
        Accepted accepted = accepted(purchaseService.purchase(storefront(event, card)));
        purchaseService.purchase(storefront(event, "4000123456789999"));       // SoldOut
        purchaseService.purchase(storefront(event, "40001234567800011"));      // InvalidRequest

        assertThat(output.getOut()).contains("Compra aceita: ingresso " + accepted.ticketId())
                .contains("cartão final 0001")
                .doesNotContain(card).doesNotContain("4000123456789999").doesNotContain("40001234567800011")
                .doesNotContain("400012345678");
        assertThat(jdbc.queryForObject("select count(*) from tickets where card_last4 <> '0001'", Integer.class))
                .isZero();
    }

    // ---------------------------------------------------------------- apoio

    private PurchaseCommand storefront(Event event, String card) {
        return PurchaseCommand.storefront(event.getId(), participant.id(), participant.email(), card);
    }

    private static PurchaseCommand partner(Event event, String email, String card) {
        return PurchaseCommand.partner(event.getId(), email, card);
    }

    private static Accepted accepted(PurchaseResult result) {
        assertThat(result).isInstanceOf(Accepted.class);
        return (Accepted) result;
    }

    private Duration scaled(long millis) {
        return SalesTestData.scaled(millis, gatewayProperties.delayScale());
    }

    /** PurchaseService sem proxy, com a fonte de códigos dada; chamado dentro de inTx. */
    private PurchaseService serviceWithCodes(TicketCodeSource codes) {
        return new PurchaseService(validator, catalog, seats, gateway, tickets, salesTickets, paymentJobs, codes,
                clock);
    }

    private PurchaseResult inTx(PurchaseService service, PurchaseCommand command) {
        return new TransactionTemplate(transactionManager).execute(s -> service.purchase(command));
    }

    private String freshCode() {
        List<String> candidates = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            candidates.add(Ids.newTicketCode());
        }
        return candidates.stream().filter(c -> !salesTickets.existsByCode(c)).findFirst().orElseThrow();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout esperando o sinal");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
