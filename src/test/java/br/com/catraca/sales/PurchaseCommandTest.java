package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.TicketChannel;
import org.junit.jupiter.api.Test;

/** Invariantes de programação do PurchaseCommand e toString sem o número completo do cartão. */
class PurchaseCommandTest {

    private static final String CARD = "4000123456780001";

    @Test
    void fabricaDaVitrineComParticipante() {
        PurchaseCommand command = PurchaseCommand.storefront("evt_abcd1234", 7L, "ana@example.com", CARD);
        assertThat(command.eventId()).isEqualTo("evt_abcd1234");
        assertThat(command.channel()).isEqualTo(TicketChannel.STOREFRONT);
        assertThat(command.participantId()).isEqualTo(7L);
        assertThat(command.buyerEmail()).isEqualTo("ana@example.com");
        assertThat(command.cardNumber()).isEqualTo(CARD);
        assertThat(command.cardLast4()).isEqualTo("0001");
    }

    @Test
    void fabricaDoParceiroSemParticipanteEAceitaCamposNulos() {
        PurchaseCommand command = PurchaseCommand.partner("evt_abcd1234", "ana@example.com", CARD);
        assertThat(command.channel()).isEqualTo(TicketChannel.PARTNER_API);
        assertThat(command.participantId()).isNull();

        // Entrada do usuário não é validada aqui: o serviço devolve InvalidRequest/EventNotAvailable.
        PurchaseCommand empty = PurchaseCommand.partner(null, null, null);
        assertThat(empty.eventId()).isNull();
        assertThat(empty.buyerEmail()).isNull();
        assertThat(empty.cardNumber()).isNull();
        assertThat(PurchaseCommand.storefront(" ", 1L, "x", "123").cardNumber()).isEqualTo("123");
    }

    @Test
    void invariantesDeCanal() {
        assertThatThrownBy(() -> new PurchaseCommand("evt_x", null, null, "a@b.com", CARD))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PurchaseCommand("evt_x", TicketChannel.STOREFRONT, null, "a@b.com", CARD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PurchaseCommand("evt_x", TicketChannel.PARTNER_API, 3L, "a@b.com", CARD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toStringMascaraOCartao() {
        String text = PurchaseCommand.storefront("evt_abcd1234", 7L, "ana@example.com", CARD).toString();
        assertThat(text).doesNotContain(CARD).doesNotContain("40001234").contains("************0001")
                .contains("evt_abcd1234").contains("STOREFRONT");

        assertThat(PurchaseCommand.partner("evt_x", "a@b.com", "4000 1234 5678 0001").toString())
                .doesNotContain("4000 1234").contains("***************0001");
        assertThat(PurchaseCommand.partner("evt_x", "a@b.com", null).toString()).contains("cardNumber=null");
        assertThat(PurchaseCommand.partner("evt_x", "a@b.com", "123").toString()).contains("cardNumber=***]");
    }
}
