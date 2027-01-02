package br.com.catraca.sales;

import br.com.catraca.domain.TicketChannel;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Objects;

/**
 * Pedido de compra de UM ingresso, de qualquer canal (vitrine ou API de parceiros).
 * A entrada do usuário (e-mail e cartão) é validada pelo PurchaseService com Bean Validation,
 * sem normalização; o construtor só confere as invariantes de programação.
 *
 * @param eventId       id do evento (evt_...); nulo/em branco => EventNotAvailable
 * @param channel       STOREFRONT | PARTNER_API (obrigatório)
 * @param participantId obrigatório em STOREFRONT, nulo em PARTNER_API
 * @param buyerEmail    validado pelo serviço, sem normalização
 * @param cardNumber    validado pelo serviço (16 dígitos); nunca persistido inteiro
 */
public record PurchaseCommand(
        String eventId,
        TicketChannel channel,
        Long participantId,
        @NotBlank @Email String buyerEmail,
        @NotNull @Pattern(regexp = "[0-9]{16}") String cardNumber) {

    /** Só invariantes de programação (NullPointerException/IllegalArgumentException). */
    public PurchaseCommand {
        Objects.requireNonNull(channel, "channel");
        if (channel == TicketChannel.STOREFRONT && participantId == null) {
            throw new IllegalArgumentException("Compra da vitrine exige participantId");
        }
        if (channel == TicketChannel.PARTNER_API && participantId != null) {
            throw new IllegalArgumentException("Compra de parceiro não tem participantId");
        }
    }

    /** Compra pela vitrine: participante logado, buyerEmail = e-mail da conta. */
    public static PurchaseCommand storefront(String eventId, long participantId, String buyerEmail,
                                             String cardNumber) {
        return new PurchaseCommand(eventId, TicketChannel.STOREFRONT, participantId, buyerEmail, cardNumber);
    }

    /** Compra pela API de parceiros: sem participante. Campos ausentes do JSON chegam como null. */
    public static PurchaseCommand partner(String eventId, String buyerEmail, String cardNumber) {
        return new PurchaseCommand(eventId, TicketChannel.PARTNER_API, null, buyerEmail, cardNumber);
    }

    /** Os 4 últimos caracteres do cartão (cardLast4), para cartão já validado. */
    String cardLast4() {
        return cardNumber.substring(cardNumber.length() - 4);
    }

    /** Mascara o cartão (ex.: ************0001). O número completo nunca vai para log. */
    @Override
    public String toString() {
        return "PurchaseCommand[eventId=" + eventId + ", channel=" + channel + ", participantId=" + participantId
                + ", buyerEmail=" + buyerEmail + ", cardNumber=" + mask(cardNumber) + "]";
    }

    /** Até 4 últimos caracteres visíveis, o resto com '*'; cartão curto (4 ou menos) fica todo mascarado. */
    static String mask(String cardNumber) {
        if (cardNumber == null) {
            return "null";
        }
        int length = cardNumber.length();
        if (length <= 4) {
            return "*".repeat(length);
        }
        return "*".repeat(length - 4) + cardNumber.substring(length - 4);
    }
}
