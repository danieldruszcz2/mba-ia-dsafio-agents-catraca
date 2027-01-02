package br.com.catraca.events;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.EventStatus;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Eventos do organizador: lista, criação, edição e publicação (R01, R02, R03), com bloqueio de
 * evento cancelado (R11). Edição e publicação travam o evento (findByIdForUpdate) como primeira
 * carga na transação; sob o lock acontecem dono, status, validações, contagem de vagas e gravação.
 */
@Service
public class EventService {

    /** Fuso do produto (PRD 15). Usado para interpretar e exibir datas. Igual a shared.DateTimes.ZONE. */
    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    private final EventRepository events;
    private final OrganizerEventQueries queries;
    private final OrganizerEvents organizerEvents;
    private final SeatService seats;
    private final Clock clock;

    public EventService(EventRepository events, OrganizerEventQueries queries, OrganizerEvents organizerEvents,
                        SeatService seats, Clock clock) {
        this.events = events;
        this.queries = queries;
        this.organizerEvents = organizerEvents;
        this.seats = seats;
        this.clock = clock;
    }

    /** Eventos do organizador, em todos os status, ordenados por startsAt crescente e depois por id. */
    @Transactional(readOnly = true)
    public List<Event> listOwned(Long organizerId) {
        Objects.requireNonNull(organizerId, "organizerId");
        return queries.findByOrganizerIdOrderByStartsAtAscIdAsc(organizerId);
    }

    /** Cria um rascunho a partir do formulário cru. Falha de validação → EventValidationException. */
    @Transactional
    public Event create(Long organizerId, EventForm form) {
        return insert(organizerId, EventInput.validate(form, clock.instant()).data());
    }

    /** Mesma regra, com entrada já tipada (fixtures de teste das outras features). */
    @Transactional
    public Event create(Long organizerId, EventData data) {
        return insert(organizerId, EventInput.validate(data, clock.instant()).data());
    }

    /**
     * Edita todos os campos. Ordem das verificações, dentro de uma transação:
     * 1) lock + dono (requireOwnedForUpdate) → OrganizerEventNotFoundException;
     * 2) status CANCELLED → EventCancelledException;
     * 3) formatos, R01 e R03 → EventValidationException (todas as violações de uma vez, no máximo uma por campo).
     */
    @Transactional
    public Event update(Long organizerId, String eventId, EventForm form) {
        Objects.requireNonNull(form, "form");
        Event event = lockEditable(organizerId, eventId);
        return apply(event, EventInput.validate(form, clock.instant()));
    }

    @Transactional
    public Event update(Long organizerId, String eventId, EventData data) {
        Objects.requireNonNull(data, "data");
        Event event = lockEditable(organizerId, eventId);
        return apply(event, EventInput.validate(data, clock.instant()));
    }

    /**
     * Lock + dono → OrganizerEventNotFoundException. CANCELLED → EventCancelledException.
     * DRAFT → PUBLISHED com publishedAt = clock.instant(). PUBLISHED → sem efeito (publishedAt não muda).
     * Não valida a data (decisão D2).
     */
    @Transactional
    public Event publish(Long organizerId, String eventId) {
        Event event = lockEditable(organizerId, eventId);
        if (event.getStatus() == EventStatus.DRAFT) {
            event.publish(clock.instant());
            return events.saveAndFlush(event);
        }
        return event;
    }

    private Event insert(Long organizerId, EventData data) {
        Objects.requireNonNull(organizerId, "organizerId");
        Event event = Event.draft(organizerId, data.name(), data.startsAt(), data.venue(), data.capacity(),
                data.priceCents());
        return events.saveAndFlush(event);
    }

    /** Lock e dono como primeira carga do evento; depois, o bloqueio de evento cancelado (R11). */
    private Event lockEditable(Long organizerId, String eventId) {
        Event event = organizerEvents.requireOwnedForUpdate(organizerId, eventId);
        if (event.getStatus() == EventStatus.CANCELLED) {
            throw new EventCancelledException(event.getId());
        }
        return event;
    }

    /** R03 contado sob o lock: a lotação não fica menor que as vagas ocupadas. Não toca em ingressos. */
    private Event apply(Event event, EventInput.Validated validated) {
        if (validated.capacity() != null) {
            validated.rejectCapacityBelow(seats.occupiedSeats(event.getId()));
        }
        EventData data = validated.data();
        event.edit(data.name(), data.startsAt(), data.venue(), data.capacity(), data.priceCents());
        return events.saveAndFlush(event);
    }
}
