package br.com.catraca.events;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.TicketStatus;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cálculo de vagas (R05). Lê a tabela de ingressos a cada chamada (sem contador desnormalizado).
 * Fora de lock o valor é uma fotografia; para decidir uma compra ou a lotação, chame depois de
 * travar o evento (findByIdForUpdate) na mesma transação.
 */
@Service
public class SeatService {

    /** Status que ocupam vaga: pendentes e confirmados (R05). */
    static final Set<TicketStatus> OCCUPYING = Collections.unmodifiableSet(
            EnumSet.of(TicketStatus.PENDING, TicketStatus.CONFIRMED));

    private final TicketCountQueries tickets;

    public SeatService(TicketCountQueries tickets) {
        this.tickets = tickets;
    }

    /** Vagas ocupadas: ingressos PENDING + CONFIRMED do evento. Evento sem ingressos ou inexistente → 0. */
    @Transactional(readOnly = true)
    public int occupiedSeats(String eventId) {
        if (eventId == null) {
            return 0;
        }
        return Math.toIntExact(tickets.countByEventIdAndStatusIn(eventId, OCCUPYING));
    }

    /** Vagas disponíveis: CANCELLED → 0; senão max(0, capacity − occupiedSeats(event.getId())). */
    @Transactional(readOnly = true)
    public int availableSeats(Event event) {
        Objects.requireNonNull(event, "event");
        if (event.getStatus() == EventStatus.CANCELLED) {
            return 0;
        }
        return available(event, occupiedSeats(event.getId()));
    }

    /** Em lote, para listagens (vitrine, API): id do evento → vagas disponíveis, numa consulta agrupada. */
    @Transactional(readOnly = true)
    public Map<String, Integer> availableSeats(Collection<Event> events) {
        Objects.requireNonNull(events, "events");
        Set<String> countable = new LinkedHashSet<>();
        for (Event event : events) {
            if (event.getStatus() != EventStatus.CANCELLED) {
                countable.add(event.getId());
            }
        }
        Map<String, Integer> occupied = new HashMap<>();
        if (!countable.isEmpty()) {
            for (Object[] row : tickets.countGroupedByEventId(countable, OCCUPYING)) {
                occupied.put((String) row[0], Math.toIntExact(((Number) row[1]).longValue()));
            }
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Event event : events) {
            int seats = event.getStatus() == EventStatus.CANCELLED
                    ? 0
                    : available(event, occupied.getOrDefault(event.getId(), 0));
            result.put(event.getId(), seats);
        }
        return Collections.unmodifiableMap(result);
    }

    /** max(0, …) defensivo: pela invariante, ocupadas nunca passam da lotação. */
    private static int available(Event event, int occupied) {
        return Math.max(0, event.getCapacity() - occupied);
    }
}
