package br.com.catraca.sales;

import br.com.catraca.domain.TicketStatus;
import java.time.Instant;

/**
 * Linha de Meus ingressos (R09, D6): projeção do ingresso com o nome e a data do evento (join por id;
 * as entidades não têm associação JPA). priceCents é o valor pago, gravado na compra.
 */
public record MyTicketView(String ticketId, String eventId, String eventName, Instant eventStartsAt,
                           TicketStatus status, String code, long priceCents, Instant createdAt) {

    /** Rótulo exato do PRD, seção 3. */
    public String statusLabel() {
        return TicketStatusLabels.of(status);
    }
}
