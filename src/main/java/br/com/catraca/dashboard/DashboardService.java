package br.com.catraca.dashboard;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.events.SeatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Painel do evento (F06.P1): os seis números de R12, somando as vendas da vitrine e da API. */
@Service
public class DashboardService {

    private final EventRepository events;
    private final DashboardQueries queries;
    private final SeatService seats;

    public DashboardService(EventRepository events, DashboardQueries queries, SeatService seats) {
        this.events = events;
        this.queries = queries;
        this.seats = seats;
    }

    /**
     * Indicadores do evento, de todos os canais (STOREFRONT e PARTNER_API).
     * 1) carrega o evento com EventRepository.findById (sem lock); inexistente → IllegalArgumentException;
     * 2) uma consulta agregada nos ingressos do evento (DashboardQueries.totals);
     * 3) availableSeats = seatService.availableSeats(event).
     * Não verifica dono: quem chama já passou pela guarda de propriedade (a página de gestão da F02).
     * Não chame numa transação que ainda vai travar o mesmo evento (regra da primeira carga com lock).
     */
    @Transactional(readOnly = true)
    public DashboardSummary summary(String eventId) {
        if (eventId == null) {
            throw new IllegalArgumentException("Evento inexistente: null");
        }
        Event event = events.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Evento inexistente: " + eventId));
        TicketTotals totals = queries.totals(eventId);
        return new DashboardSummary(
                Math.toIntExact(totals.getConfirmed()),
                Math.toIntExact(totals.getPending()),
                Math.toIntExact(totals.getCheckins()),
                seats.availableSeats(event),
                totals.getRevenue().longValue(),
                Math.toIntExact(totals.getRefunded()));
    }
}
