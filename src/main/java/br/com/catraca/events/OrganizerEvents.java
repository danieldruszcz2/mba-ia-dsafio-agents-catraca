package br.com.catraca.events;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Guarda de propriedade (R13): cada organizador só vê e opera os próprios eventos. */
@Service
public class OrganizerEvents {

    private final EventRepository events;

    public OrganizerEvents(EventRepository events) {
        this.events = events;
    }

    /** O evento, se existir e for do organizador; senão OrganizerEventNotFoundException. */
    @Transactional(readOnly = true)
    public Event requireOwned(Long organizerId, String eventId) {
        if (organizerId == null || eventId == null) {
            throw new OrganizerEventNotFoundException();
        }
        return owned(organizerId, events.findById(eventId));
    }

    /**
     * Igual, com lock de escrita (EventRepository.findByIdForUpdate). Exige transação ativa (MANDATORY).
     * A F02 usa na edição e na publicação; a F07 pode usar no cancelamento. Deve ser a primeira carga
     * do evento na transação (cache de primeiro nível do Hibernate).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Event requireOwnedForUpdate(Long organizerId, String eventId) {
        if (organizerId == null || eventId == null) {
            throw new OrganizerEventNotFoundException();
        }
        return owned(organizerId, events.findByIdForUpdate(eventId));
    }

    private static Event owned(Long organizerId, Optional<Event> event) {
        return event.filter(e -> organizerId.equals(e.getOrganizerId()))
                .orElseThrow(OrganizerEventNotFoundException::new);
    }
}
