package br.com.catraca.checkin;

import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.TicketStatus;
import java.time.Instant;

/**
 * Projeção do ingresso para o check-in, com o status do evento dele, lidos numa única instrução
 * ({@link CheckinTicketQueries#findStateByCode}). Projeção, não entidade: não entra no cache de
 * primeiro nível do Hibernate, então cada leitura vem do banco.
 *
 * @param id          id do ingresso (tkt_...)
 * @param eventId     evento do ingresso
 * @param status      status do ingresso
 * @param checkedInAt instante do check-in; nulo se ainda não entrou
 * @param eventStatus status do evento do ingresso, lido na mesma instrução
 */
public record TicketCheckState(String id, String eventId, TicketStatus status, Instant checkedInAt,
                               EventStatus eventStatus) {
}
