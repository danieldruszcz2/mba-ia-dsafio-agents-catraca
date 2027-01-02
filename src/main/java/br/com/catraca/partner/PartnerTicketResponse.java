package br.com.catraca.partner;

import br.com.catraca.domain.Ticket;
import java.util.Objects;

/** Resposta de GET /api/partner/tickets/{ticketId} (PRD 6.3), com exatamente os campos do contrato. */
public record PartnerTicketResponse(String ticketId, String code, String eventId, String status, boolean checkedIn) {

    /**
     * ticketId = getId(), code = getCode(), eventId = getEventId(),
     * status = getStatus().apiValue() (F01: pending, confirmed, declined, cancelled, refunded),
     * checkedIn = isCheckedIn() (checkedInAt preenchido; vale também para estornado que passou pelo check-in).
     */
    public static PartnerTicketResponse of(Ticket ticket) {
        Objects.requireNonNull(ticket, "ticket");
        return new PartnerTicketResponse(ticket.getId(), ticket.getCode(), ticket.getEventId(),
                ticket.getStatus().apiValue(), ticket.isCheckedIn());
    }
}
