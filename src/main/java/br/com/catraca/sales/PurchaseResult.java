package br.com.catraca.sales;

import br.com.catraca.domain.TicketStatus;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/** Resultado de PurchaseService.purchase: switch exaustivo na vitrine e na API de parceiros. */
public sealed interface PurchaseResult {

    /** Compra aceita: ingresso criado como PENDING e pagamento agendado. status é sempre PENDING. */
    record Accepted(String ticketId, String code, String eventId, TicketStatus status, long priceCents)
            implements PurchaseResult {
    }

    /** Entrada inválida (PRD 6.2, ordem 1). Nenhum dado foi lido nem gravado. */
    record InvalidRequest(Set<Field> invalidFields) implements PurchaseResult {

        public InvalidRequest {
            Objects.requireNonNull(invalidFields, "invalidFields");
            if (invalidFields.isEmpty()) {
                throw new IllegalArgumentException("InvalidRequest sem campos inválidos");
            }
            invalidFields = Collections.unmodifiableSet(EnumSet.copyOf(invalidFields));
        }

        public enum Field { BUYER_EMAIL, CARD_NUMBER }
    }

    /** Evento inexistente, em rascunho ou cancelado (PRD 6.2, ordem 2). */
    record EventNotAvailable(String eventId) implements PurchaseResult {
    }

    /** Sem vaga disponível (R07; PRD 6.2, ordem 3). */
    record SoldOut(String eventId) implements PurchaseResult {
    }
}
