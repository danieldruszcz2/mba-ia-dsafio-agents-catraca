package br.com.catraca.partner;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Valores do contrato fixo para status (TicketStatus.apiValue() da F01) e checkedIn. */
class PartnerTicketResponseTest {

    private static final Instant NOW = Instant.parse("2027-01-02T12:00:00Z");

    @ParameterizedTest
    @CsvSource({"PENDING, pending", "CONFIRMED, confirmed", "DECLINED, declined", "CANCELLED, cancelled",
            "REFUNDED, refunded"})
    void osCincoStatusSaemEmMinusculasComoNoContrato(TicketStatus status, String expected) {
        assertThat(status.apiValue()).isEqualTo(expected);
        assertThat(PartnerTicketResponse.of(ticketIn(status)).status()).isEqualTo(expected);
    }

    @Test
    void camposVemDoIngresso() {
        Ticket ticket = pending();
        PartnerTicketResponse response = PartnerTicketResponse.of(ticket);
        assertThat(response.ticketId()).isEqualTo(ticket.getId()).matches("^tkt_[a-z0-9]{8}$");
        assertThat(response.code()).isEqualTo("K7Q2M9XA");
        assertThat(response.eventId()).isEqualTo("evt_8f2k9q1z");
        assertThat(response.status()).isEqualTo("pending");
        assertThat(response.checkedIn()).isFalse();
    }

    @Test
    void checkedInVerdadeiroComCheckInEMantidoNoEstorno() {
        Ticket ticket = pending();
        ticket.confirm();
        assertThat(PartnerTicketResponse.of(ticket).checkedIn()).isFalse();
        ticket.checkIn(NOW);
        assertThat(PartnerTicketResponse.of(ticket)).extracting(PartnerTicketResponse::status,
                PartnerTicketResponse::checkedIn).containsExactly("confirmed", true);
        ticket.refund();
        assertThat(PartnerTicketResponse.of(ticket)).extracting(PartnerTicketResponse::status,
                PartnerTicketResponse::checkedIn).containsExactly("refunded", true);
    }

    @Test
    void exatamenteOsCamposDoContrato() {
        assertThat(Arrays.stream(PartnerTicketResponse.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("ticketId", "code", "eventId", "status", "checkedIn");
    }

    private static Ticket pending() {
        return Ticket.pending("evt_8f2k9q1z", "K7Q2M9XA", 10000, TicketChannel.PARTNER_API, null, "ana@example.com",
                "0001", NOW);
    }

    private static Ticket ticketIn(TicketStatus status) {
        Ticket ticket = pending();
        switch (status) {
            case PENDING -> { }
            case CONFIRMED -> ticket.confirm();
            case DECLINED -> ticket.decline();
            case CANCELLED -> ticket.cancel();
            case REFUNDED -> {
                ticket.confirm();
                ticket.refund();
            }
        }
        return ticket;
    }
}
