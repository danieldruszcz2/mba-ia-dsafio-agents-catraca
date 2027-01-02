package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.shared.DateTimes;

/** Linha de "Meus eventos", pronta para a view (open-in-view=false). */
public record EventListItem(String id, String name, String startsAt, String venue, String status) {

    static EventListItem of(Event event) {
        return new EventListItem(event.getId(), event.getName(), DateTimes.format(event.getStartsAt()),
                event.getVenue(), event.getStatus().label());
    }
}
