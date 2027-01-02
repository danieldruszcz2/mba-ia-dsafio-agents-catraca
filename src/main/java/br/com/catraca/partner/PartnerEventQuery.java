package br.com.catraca.partner;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventCatalog;
import br.com.catraca.events.SeatService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Listagem da API (CA-F04-01): o catálogo da F02 (publicados, por startsAt e depois id, sem filtro
 * por data) com as vagas de todos numa consulta agrupada (SeatService, sem N+1). Só leitura, sem lock:
 * é uma fotografia, como a vitrine; a compra decide de novo sob o lock.
 */
@Service
public class PartnerEventQuery {

    private final EventCatalog eventCatalog;
    private final SeatService seatService;

    public PartnerEventQuery(EventCatalog eventCatalog, SeatService seatService) {
        this.eventCatalog = eventCatalog;
        this.seatService = seatService;
    }

    /**
     * eventCatalog.listOnSale() e seatService.availableSeats(eventos) numa chamada em lote; mantém a
     * ordem do catálogo. Lista vazia → []. Evento ausente do mapa de vagas → IllegalStateException
     * (defeito da F02).
     */
    @Transactional(readOnly = true)
    public List<PartnerEventResponse> listOnSale() {
        List<Event> events = eventCatalog.listOnSale();
        if (events.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> available = seatService.availableSeats(events);
        List<PartnerEventResponse> result = new ArrayList<>(events.size());
        for (Event event : events) {
            Integer seats = available.get(event.getId());
            if (seats == null) {
                throw new IllegalStateException("Vagas não calculadas para o evento " + event.getId());
            }
            result.add(PartnerEventResponse.of(event, seats));
        }
        return List.copyOf(result);
    }
}
