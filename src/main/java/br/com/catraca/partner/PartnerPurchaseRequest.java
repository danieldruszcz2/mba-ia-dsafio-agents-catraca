package br.com.catraca.partner;

import tools.jackson.databind.JsonNode;

/**
 * Corpo de POST /api/partner/events/{eventId}/purchases (D1). Campo ausente ou null vira null; o
 * PurchaseService (F03) decide se é válido. Os valores não são normalizados.
 */
public record PartnerPurchaseRequest(String buyerEmail, String cardNumber) {

    static final String BUYER_EMAIL = "buyerEmail";
    static final String CARD_NUMBER = "cardNumber";

    /**
     * Lê o corpo já convertido em árvore JSON.
     * - body nulo ou que não é objeto JSON ([], "x", 1, null) → InvalidPartnerRequestException;
     * - campo presente com valor que não é string JSON (número, booleano, objeto, array) → InvalidPartnerRequestException;
     * - campo ausente ou com null JSON → componente null;
     * - string → o valor exato, sem trim nem normalização;
     * - outros campos do objeto são ignorados.
     */
    public static PartnerPurchaseRequest from(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidPartnerRequestException();
        }
        return new PartnerPurchaseRequest(string(body, BUYER_EMAIL), string(body, CARD_NUMBER));
    }

    /** Valor string do campo; ausente ou null → null; outro tipo → InvalidPartnerRequestException. */
    private static String string(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull() || value.isMissingNode()) {
            return null;
        }
        if (!value.isString()) {
            throw new InvalidPartnerRequestException();
        }
        return value.stringValue();
    }

    /** Mascara o cartão (só os 4 últimos caracteres): o número completo nunca vai para log. */
    @Override
    public String toString() {
        String card = cardNumber == null ? "null"
                : cardNumber.length() <= 4 ? "*".repeat(cardNumber.length())
                : "*".repeat(cardNumber.length() - 4) + cardNumber.substring(cardNumber.length() - 4);
        return "PartnerPurchaseRequest[buyerEmail=" + buyerEmail + ", cardNumber=" + card + "]";
    }
}
