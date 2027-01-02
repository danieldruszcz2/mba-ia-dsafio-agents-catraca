package br.com.catraca.partner;

import br.com.catraca.domain.TicketRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Consulta de ingresso da API (CA-F04-04): qualquer canal, só leitura, a partir do estado gravado. */
@Service
public class PartnerTicketQuery {

    private final TicketRepository ticketRepository;

    public PartnerTicketQuery(TicketRepository ticketRepository) {
        this.ticketRepository = ticketRepository;
    }

    /** ticketRepository.findById(ticketId).map(PartnerTicketResponse::of). Qualquer canal; não valida o formato do id (D9). */
    @Transactional(readOnly = true)
    public Optional<PartnerTicketResponse> find(String ticketId) {
        if (ticketId == null) {
            return Optional.empty();
        }
        return ticketRepository.findById(ticketId).map(PartnerTicketResponse::of);
    }
}
