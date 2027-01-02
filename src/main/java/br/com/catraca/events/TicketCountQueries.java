package br.com.catraca.events;

import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Contagens de ingressos para o cálculo de vagas (R05). Só leitura; consultas do pacote da F02. */
public interface TicketCountQueries extends Repository<Ticket, String> {

    /** Ingressos do evento com um dos status dados. */
    long countByEventIdAndStatusIn(String eventId, Collection<TicketStatus> statuses);

    /**
     * Contagem agrupada por evento, numa consulta: cada linha é {eventId (String), quantidade (Long)}.
     * Eventos sem nenhum ingresso nos status dados não aparecem.
     */
    @Query("""
            select t.eventId, count(t) from Ticket t
            where t.eventId in :eventIds and t.status in :statuses
            group by t.eventId
            """)
    List<Object[]> countGroupedByEventId(@Param("eventIds") Collection<String> eventIds,
                                         @Param("statuses") Collection<TicketStatus> statuses);
}
