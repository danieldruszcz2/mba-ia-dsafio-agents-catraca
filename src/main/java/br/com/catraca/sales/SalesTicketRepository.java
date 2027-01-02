package br.com.catraca.sales;

import br.com.catraca.domain.Ticket;
import org.springframework.data.repository.Repository;

/** Consultas de ingressos do pacote sales (AGENTS, regra 9). Gravação do ingresso: domain.TicketRepository. */
public interface SalesTicketRepository extends Repository<Ticket, String> {

    /** O código já foi usado por algum ingresso (índice único tickets_code_key). */
    boolean existsByCode(String code);
}
