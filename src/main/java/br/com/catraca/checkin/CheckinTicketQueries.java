package br.com.catraca.checkin;

import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Consultas de ingressos do check-in (AGENTS, regra 9). Nunca carrega a entidade Ticket. */
public interface CheckinTicketQueries extends Repository<Ticket, String> {

    /**
     * O ingresso do código e o status do evento dele, numa única instrução (junção ad hoc, sem
     * associação JPA). No PostgreSQL (READ COMMITTED) uma instrução enxerga um único estado: como o
     * cancelamento muda evento e ingressos no mesmo commit, os dois status lidos aqui são coerentes.
     * Código no formato do banco (já normalizado); índice único tickets_code_key: no máximo um.
     */
    @Query("""
            select new br.com.catraca.checkin.TicketCheckState(t.id, t.eventId, t.status, t.checkedInAt, e.status)
            from Ticket t join Event e on e.id = t.eventId
            where t.code = :code
            """)
    Optional<TicketCheckState> findStateByCode(@Param("code") String code);

    /**
     * Atualização condicional do check-in: grava checkedInAt só se o ingresso ainda estiver CONFIRMED e
     * sem check-in. Devolve as linhas afetadas (0 ou 1). Numa corrida, o UPDATE que espera o lock da
     * linha reavalia o WHERE sobre a versão nova e afeta 0 linha. Exige transação.
     */
    default int markCheckedIn(String ticketId, Instant now) {
        return markCheckedInIfCurrent(ticketId, now, TicketStatus.CONFIRMED);
    }

    /** Use {@link #markCheckedIn(String, Instant)}. */
    @Modifying
    @Query("""
            update Ticket t set t.checkedInAt = :now
            where t.id = :ticketId and t.status = :status and t.checkedInAt is null
            """)
    int markCheckedInIfCurrent(@Param("ticketId") String ticketId, @Param("now") Instant now,
                               @Param("status") TicketStatus status);
}
