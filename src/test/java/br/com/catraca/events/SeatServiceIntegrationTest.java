package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Cálculo de vagas (R05, CA-F02-06): só PENDING e CONFIRMED ocupam; cancelado → 0. */
class SeatServiceIntegrationTest extends IntegrationTestBase {

    @Autowired
    SeatService seats;
    @Autowired
    EventRepository events;

    private Long organizerId;

    @BeforeEach
    void setUp() {
        organizerId = testUsers.organizerA().id();
    }

    @ParameterizedTest
    @EnumSource(TicketStatus.class)
    void cadaStatusDeIngresso(TicketStatus status) {
        Event event = fixtures.publishedEvent(organizerId, 10, 10000);
        fixtures.ticket(event.getId(), status);

        boolean occupies = status == TicketStatus.PENDING || status == TicketStatus.CONFIRMED;
        assertThat(seats.occupiedSeats(event.getId())).as(status.name()).isEqualTo(occupies ? 1 : 0);
        assertThat(seats.availableSeats(reload(event))).as(status.name()).isEqualTo(occupies ? 9 : 10);
    }

    @Test
    void disponiveisSaoLotacaoMenosPendentesMaisConfirmados() {
        Event event = fixtures.publishedEvent(organizerId, 10, 10000);
        for (TicketStatus status : List.of(TicketStatus.PENDING, TicketStatus.PENDING, TicketStatus.CONFIRMED,
                TicketStatus.CONFIRMED, TicketStatus.CONFIRMED, TicketStatus.DECLINED, TicketStatus.CANCELLED,
                TicketStatus.REFUNDED)) {
            fixtures.ticket(event.getId(), status);
        }
        fixtures.checkedInTicket(event.getId()); // confirmado com check-in continua ocupando

        assertThat(seats.occupiedSeats(event.getId())).isEqualTo(6);
        assertThat(seats.availableSeats(reload(event))).isEqualTo(4);
    }

    @Test
    void semIngressosDisponiveisIgualALotacao() {
        Event draft = fixtures.draftEvent(organizerId, 7, 10000);
        Event published = fixtures.publishedEvent(organizerId, 5, 10000);
        assertThat(seats.occupiedSeats(draft.getId())).isZero();
        assertThat(seats.availableSeats(draft)).isEqualTo(7);
        assertThat(seats.availableSeats(published)).isEqualTo(5);
    }

    @Test
    void lotacaoCompletaDaZeroDisponiveis() {
        Event event = fixtures.publishedEvent(organizerId, 2, 10000);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        assertThat(seats.availableSeats(reload(event))).isZero();
    }

    @Test
    void eventoInexistenteTemZeroOcupadas() {
        assertThat(seats.occupiedSeats("evt_naoexis0")).isZero();
        assertThat(seats.occupiedSeats(null)).isZero();
    }

    @Test
    void eventoCanceladoTemZeroDisponiveis() {
        Event event = fixtures.publishedEvent(organizerId, 10, 10000);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Event cancelled = fixtures.cancel(event.getId());

        assertThat(cancelled.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(seats.availableSeats(cancelled)).isZero();
        assertThat(seats.availableSeats(fixtures.cancelledEvent(organizerId, 3, 10000))).isZero();
    }

    @Test
    void versaoEmLote() {
        Event a = fixtures.publishedEvent(organizerId, 10, 10000);
        Event b = fixtures.publishedEvent(organizerId, 3, 10000);
        Event empty = fixtures.publishedEvent(organizerId, 4, 10000);
        Event draft = fixtures.draftEvent(organizerId, 6, 10000);
        Event cancelled = fixtures.publishedEvent(organizerId, 8, 10000);
        Event other = fixtures.publishedEvent(testUsers.organizerB().id(), 5, 10000);
        fixtures.ticket(a.getId(), TicketStatus.PENDING);
        fixtures.ticket(a.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(a.getId(), TicketStatus.DECLINED);
        fixtures.ticket(b.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(b.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(b.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(draft.getId(), TicketStatus.PENDING);
        fixtures.ticket(cancelled.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(other.getId(), TicketStatus.PENDING);
        cancelled = fixtures.cancel(cancelled.getId());

        List<Event> listed = List.of(reload(a), reload(b), empty, reload(draft), cancelled);
        Map<String, Integer> result = seats.availableSeats(listed);

        assertThat(result).containsExactly(
                Map.entry(a.getId(), 8),
                Map.entry(b.getId(), 0),
                Map.entry(empty.getId(), 4),
                Map.entry(draft.getId(), 5),
                Map.entry(cancelled.getId(), 0));
        for (Event event : listed) {
            assertThat(result.get(event.getId())).as(event.getId()).isEqualTo(seats.availableSeats(event));
        }
        assertThat(seats.availableSeats(List.of())).isEmpty();
    }

    private Event reload(Event event) {
        return events.findById(event.getId()).orElseThrow();
    }
}
