package br.com.catraca.events;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

/** Consultas de eventos da F02 (lista do organizador e catálogo). Sem lock: fotografias para exibição. */
public interface OrganizerEventQueries extends Repository<Event, String> {

    /** Eventos do organizador, em todos os status, por startsAt crescente e depois por id. */
    List<Event> findByOrganizerIdOrderByStartsAtAscIdAsc(Long organizerId);

    /** Eventos no status dado, por startsAt crescente e depois por id. */
    List<Event> findByStatusOrderByStartsAtAscIdAsc(EventStatus status);

    Optional<Event> findByIdAndStatus(String id, EventStatus status);
}
