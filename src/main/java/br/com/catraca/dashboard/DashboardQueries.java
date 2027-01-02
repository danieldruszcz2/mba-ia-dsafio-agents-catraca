package br.com.catraca.dashboard;

import br.com.catraca.domain.Ticket;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Consulta do painel (R12), só leitura, no pacote da F06. Uma instrução agregada nos ingressos do
 * evento: os cinco totais vêm do mesmo snapshot. O canal de venda não filtra nada (vitrine e API
 * somadas); DECLINED e CANCELLED não entram em nenhum total.
 */
public interface DashboardQueries extends Repository<Ticket, String> {

    /**
     * Totais dos ingressos do evento. Sem GROUP BY: sempre uma linha, com zeros quando não há ingressos
     * (ou o id não existe). CAST(... AS bigint) em vez de ::bigint, para não confundir o parser de
     * parâmetros nomeados do Hibernate.
     */
    @Query(nativeQuery = true, value = """
            SELECT CAST(COUNT(*) FILTER (WHERE t.status = 'CONFIRMED') AS bigint)                                AS confirmed,
                   CAST(COUNT(*) FILTER (WHERE t.status = 'PENDING') AS bigint)                                  AS pending,
                   CAST(COUNT(*) FILTER (WHERE t.status = 'CONFIRMED' AND t.checked_in_at IS NOT NULL) AS bigint) AS checkins,
                   CAST(COALESCE(SUM(t.price_cents) FILTER (WHERE t.status = 'CONFIRMED'), 0) AS bigint)         AS revenue,
                   CAST(COUNT(*) FILTER (WHERE t.status = 'REFUNDED') AS bigint)                                 AS refunded
              FROM tickets t
             WHERE t.event_id = :eventId
            """)
    TicketTotals totals(@Param("eventId") String eventId);
}
