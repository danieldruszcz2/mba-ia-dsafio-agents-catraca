package br.com.catraca.events;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.EventStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Catálogo de eventos à venda (R02): publicados e, portanto, não cancelados (os triggers da F01 só
 * deixam um evento sair de PUBLISHED para CANCELLED). Não filtra por data (decisão D2).
 */
@Service
public class EventCatalog {

    private final OrganizerEventQueries queries;
    private final EventRepository events;

    public EventCatalog(OrganizerEventQueries queries, EventRepository events) {
        this.queries = queries;
        this.events = events;
    }

    /** Eventos à venda: status PUBLISHED (portanto não cancelados), por startsAt crescente e depois por id. */
    @Transactional(readOnly = true)
    public List<Event> listOnSale() {
        return queries.findByStatusOrderByStartsAtAscIdAsc(EventStatus.PUBLISHED);
    }

    /** O evento, se estiver à venda; vazio se não existir, estiver em DRAFT ou CANCELLED. */
    @Transactional(readOnly = true)
    public Optional<Event> findOnSale(String eventId) {
        if (eventId == null) {
            return Optional.empty();
        }
        return queries.findByIdAndStatus(eventId, EventStatus.PUBLISHED);
    }

    /**
     * Igual a findOnSale, mas lê com lock de escrita (EventRepository.findByIdForUpdate).
     * Exige transação ativa (Propagation.MANDATORY). Feito para a compra (F03.P1):
     * lock → está à venda? → seatService.availableSeats(evento) → cria o ingresso, tudo na mesma transação.
     * Deve ser a primeira carga do evento na transação (cache de primeiro nível do Hibernate).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Event> findOnSaleForUpdate(String eventId) {
        if (eventId == null) {
            return Optional.empty();
        }
        return events.findByIdForUpdate(eventId).filter(EventCatalog::isOnSale);
    }

    /** Definição única de "à venda", para quem já tem o evento em mãos. */
    public static boolean isOnSale(Event event) {
        return event != null && event.getStatus() == EventStatus.PUBLISHED;
    }
}
