package br.com.catraca.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventData;
import br.com.catraca.events.EventService;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PaymentWorker;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseService;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * DashboardService (F06.P1 a) com as features reais: eventos pelo EventService da F02, ingressos pelo
 * PurchaseService da F03 (vitrine e API), pagamentos por PaymentWorker.processDueJobs(Instant) com o
 * relógio parado. Check-in e estorno pelas transições que os triggers aceitam (DomainFixtures).
 */
class DashboardServiceIntegrationTest extends IntegrationTestBase {

    private static final String APPROVE_FAST = "4000000000000001";
    private static final String DECLINE_FAST = "4000000000000002";
    private static final String APPROVE_SLOW = "4000000000000003";
    private static final String PARTNER_EMAIL = "comprador@parceiro.test";

    @Autowired
    DashboardService dashboard;
    @Autowired
    EventService eventService;
    @Autowired
    PurchaseService purchaseService;
    @Autowired
    PaymentWorker worker;
    @Autowired
    SeatService seatService;
    @Autowired
    EventRepository events;

    private CurrentUser organizer;
    private CurrentUser participant;

    @BeforeEach
    void setUp() {
        organizer = testUsers.organizerA();
        participant = testUsers.participant();
    }

    /** R03: mudança de preço entre compras; a receita soma o preço gravado em cada ingresso. */
    @Test
    void revenueUsesRecordedPrice() {
        Event event = published("Preço vigente", 5, 10000);
        String first = storefront(event, APPROVE_FAST);
        resolvePayments();

        eventService.update(organizer.id(), event.getId(), data("Preço vigente", 5, 15000));
        String second = storefront(event, APPROVE_FAST);
        resolvePayments();

        assertThat(status(first)).isEqualTo("CONFIRMED");
        assertThat(status(second)).isEqualTo("CONFIRMED");
        DashboardSummary summary = dashboard.summary(event.getId());
        assertThat(summary.confirmed()).isEqualTo(2);
        assertThat(summary.revenueCents()).as("10000 + 15000, não 2 × 15000").isEqualTo(25_000L);
        assertThat(events.findById(event.getId()).orElseThrow().getPriceCents()).isEqualTo(15_000L);
    }

    /** Check-in em confirmado conta em Confirmados e em Check-ins. */
    @Test
    void checkinCountsOnlyConfirmed() {
        Event event = published("Check-in", 5, 8000);
        String entered = storefront(event, APPROVE_FAST);
        partner(event, APPROVE_FAST);
        resolvePayments();
        fixtures.checkIn(entered);

        DashboardSummary summary = dashboard.summary(event.getId());
        assertThat(summary.confirmed()).as("inclui o que passou pelo check-in").isEqualTo(2);
        assertThat(summary.checkins()).isEqualTo(1);
        assertThat(summary.revenueCents()).isEqualTo(16_000L);
        assertThat(summary.pending()).isZero();
        assertThat(summary.refunded()).isZero();
        assertThat(summary.availableSeats()).isEqualTo(3);
    }

    /** Estornado com check-in: só em Estornados; fora de Confirmados, Check-ins e Receita. */
    @Test
    void refundedWithCheckinIsOnlyRefunded() {
        Event event = published("Estorno", 5, 8000);
        String entered = storefront(event, APPROVE_FAST);
        resolvePayments();
        fixtures.checkIn(entered);
        assertThat(dashboard.summary(event.getId()).checkins()).isEqualTo(1);

        fixtures.cancel(event.getId());
        fixtures.refund(entered);

        assertThat(jdbc.queryForObject("select checked_in_at is not null from tickets where id = ?", Boolean.class,
                entered)).as("o estorno mantém o registro do check-in").isTrue();
        assertThat(dashboard.summary(event.getId())).isEqualTo(new DashboardSummary(0, 0, 0, 0, 0L, 1));
    }

    /** Recusados e cancelados não aparecem em nenhum número; só deixam de ocupar vaga. */
    @Test
    void declinedAndCancelledInNoNumber() {
        Event event = published("Recusados", 4, 9000);
        String declined = storefront(event, DECLINE_FAST);
        partner(event, DECLINE_FAST);
        String slow = storefront(event, APPROVE_SLOW);
        // PENDING -> CANCELLED (como o cancelamento da F07); a resposta que chega depois não muda o ingresso.
        jdbc.update("update tickets set status = 'CANCELLED' where id = ? and status = 'PENDING'", slow);
        resolvePayments();
        fixtures.ticket(event.getId(), TicketStatus.CANCELLED);

        assertThat(status(declined)).isEqualTo("DECLINED");
        assertThat(status(slow)).isEqualTo("CANCELLED");
        assertThat(dashboard.summary(event.getId())).isEqualTo(new DashboardSummary(0, 0, 0, 4, 0L, 0));
    }

    /** Compra 0003 sem processar: Pendentes 1, receita igual (o pendente ocupa vaga, não é receita). */
    @Test
    void pendingNotInRevenue() {
        Event event = published("Pendente", 3, 12000);
        storefront(event, APPROVE_FAST);
        resolvePayments();
        DashboardSummary before = dashboard.summary(event.getId());
        assertThat(before).isEqualTo(new DashboardSummary(1, 0, 0, 2, 12_000L, 0));

        String slow = storefront(event, APPROVE_SLOW);

        assertThat(status(slow)).isEqualTo("PENDING");
        DashboardSummary after = dashboard.summary(event.getId());
        assertThat(after).isEqualTo(new DashboardSummary(1, 1, 0, 1, 12_000L, 0));
    }

    /** Vitrine e API (PurchaseService com os dois canais) somadas em todos os indicadores. */
    @Test
    void countsBothChannels() {
        Event event = published("Canais", 10, 5000);
        storefront(event, APPROVE_FAST);
        String partnerConfirmed = partner(event, APPROVE_FAST);
        partner(event, APPROVE_FAST);
        storefront(event, DECLINE_FAST);
        resolvePayments();
        storefront(event, APPROVE_SLOW);
        partner(event, APPROVE_SLOW);
        fixtures.checkIn(partnerConfirmed);

        assertThat(jdbc.queryForList("""
                select channel || ':' || status from tickets where event_id = ? order by 1""", String.class,
                event.getId())).containsExactly("PARTNER_API:CONFIRMED", "PARTNER_API:CONFIRMED",
                "PARTNER_API:PENDING", "STOREFRONT:CONFIRMED", "STOREFRONT:DECLINED", "STOREFRONT:PENDING");
        assertThat(dashboard.summary(event.getId())).isEqualTo(new DashboardSummary(3, 2, 1, 5, 15_000L, 0));
    }

    /** Vagas disponíveis = SeatService.availableSeats(event) em publicado, rascunho e cancelado. */
    @Test
    void availableSeatsMatchesSeatService() {
        Event event = published("Vagas", 6, 7000);
        storefront(event, APPROVE_FAST);
        partner(event, DECLINE_FAST);
        resolvePayments();
        storefront(event, APPROVE_SLOW);
        assertThat(dashboard.summary(event.getId()).availableSeats()).isEqualTo(4)
                .isEqualTo(seatService.availableSeats(reload(event)));

        Event draft = eventService.create(organizer.id(), data("Rascunho", 7, 7000));
        assertThat(dashboard.summary(draft.getId()).availableSeats()).isEqualTo(7)
                .isEqualTo(seatService.availableSeats(reload(draft)));

        fixtures.cancel(event.getId());
        assertThat(dashboard.summary(event.getId()).availableSeats()).isZero()
                .isEqualTo(seatService.availableSeats(reload(event)));
    }

    @Test
    void unknownEventFails() {
        assertThatThrownBy(() -> dashboard.summary("evt_naoexis0")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dashboard.summary(null)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- apoio

    private EventData data(String name, int capacity, long priceCents) {
        return new EventData(name, clock.instant().plus(Duration.ofDays(20)), "Bar do Painel", capacity, priceCents);
    }

    private Event published(String name, int capacity, long priceCents) {
        Event event = eventService.create(organizer.id(), data(name, capacity, priceCents));
        return eventService.publish(organizer.id(), event.getId());
    }

    private Event reload(Event event) {
        return events.findById(event.getId()).orElseThrow();
    }

    private String storefront(Event event, String card) {
        return accepted(purchaseService.purchase(
                PurchaseCommand.storefront(event.getId(), participant.id(), participant.email(), card)));
    }

    private String partner(Event event, String card) {
        return accepted(purchaseService.purchase(PurchaseCommand.partner(event.getId(), PARTNER_EMAIL, card)));
    }

    private static String accepted(PurchaseResult result) {
        assertThat(result).isInstanceOf(PurchaseResult.Accepted.class);
        return ((PurchaseResult.Accepted) result).ticketId();
    }

    /** Aplica todas as respostas já agendadas (o relógio parado impede o worker agendado de aplicá-las). */
    private void resolvePayments() {
        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));
    }


    private String status(String ticketId) {
        return jdbc.queryForObject("select status from tickets where id = ?", String.class, ticketId);
    }
}
