package br.com.catraca.sales;

import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Consultas de ingressos do pacote sales (AGENTS, regra 9). Gravação do ingresso: domain.TicketRepository. */
public interface SalesTicketRepository extends Repository<Ticket, String> {

    /** O código já foi usado por algum ingresso (índice único tickets_code_key). */
    boolean existsByCode(String code);

    /**
     * Aplica a resposta do gateway só se o ingresso ainda estiver pendente (R08, R11). Devolve as linhas
     * afetadas (0 ou 1). O WHERE é a primeira barreira; o trigger de transição da F01, a segunda.
     * Exige transação (a do PaymentJobProcessor). Não limpa o contexto de persistência: o job travado
     * na mesma transação continua gerenciado.
     */
    @Modifying
    @Query("update Ticket t set t.status = :to where t.id = :ticketId and t.status = :from")
    int updateStatusIfCurrent(@Param("ticketId") String ticketId, @Param("from") TicketStatus from,
                              @Param("to") TicketStatus to);

    /** PENDING → to, só se ainda PENDING. */
    default int applyIfPending(String ticketId, TicketStatus to) {
        return updateStatusIfCurrent(ticketId, TicketStatus.PENDING, to);
    }

    /** Status atual do ingresso (para o log de resposta ignorada). */
    @Query("select t.status from Ticket t where t.id = :ticketId")
    Optional<TicketStatus> findStatusById(@Param("ticketId") String ticketId);
}
