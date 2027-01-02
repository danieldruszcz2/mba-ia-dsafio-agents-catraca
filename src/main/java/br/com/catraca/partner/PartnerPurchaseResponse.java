package br.com.catraca.partner;

import br.com.catraca.sales.PurchaseResult;
import java.util.Objects;

/** Resposta 202 da compra (PRD 6.2). status é sempre "pending". */
public record PartnerPurchaseResponse(String ticketId, String code, String status) {

    /** ticketId e code do Accepted; status = accepted.status().apiValue() (F01). */
    public static PartnerPurchaseResponse of(PurchaseResult.Accepted accepted) {
        Objects.requireNonNull(accepted, "accepted");
        return new PartnerPurchaseResponse(accepted.ticketId(), accepted.code(), accepted.status().apiValue());
    }
}
