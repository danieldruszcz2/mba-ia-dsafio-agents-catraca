package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.shared.DateTimes;
import br.com.catraca.shared.Money;

/**
 * Resumo do evento na página de gestão (atributo "event"), montado dentro da transação de
 * ManagementPage.render (open-in-view=false). Vagas do SeatService (decisão D5).
 */
public record ManagedEventView(
        String id,
        String name,
        String status,
        String startsAt,
        String venue,
        int capacity,
        String price,
        int occupiedSeats,
        int availableSeats,
        boolean editable,
        boolean publishable) {

    static ManagedEventView of(Event event, int occupiedSeats, int availableSeats) {
        return new ManagedEventView(
                event.getId(),
                event.getName(),
                event.getStatus().label(),
                DateTimes.format(event.getStartsAt()),
                event.getVenue(),
                event.getCapacity(),
                Money.format(event.getPriceCents()),
                occupiedSeats,
                availableSeats,
                event.getStatus() != EventStatus.CANCELLED,
                event.getStatus() == EventStatus.DRAFT);
    }
}
