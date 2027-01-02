package br.com.catraca.partner;

/**
 * Corpo da compra que não tem a forma esperada (D1). Vira 422 invalid_request no advice da F04.
 * Sem mensagem com dados do corpo e sem stack trace (é um caso de entrada, não um defeito).
 */
public class InvalidPartnerRequestException extends RuntimeException {

    public InvalidPartnerRequestException() {
        super("Corpo da compra inválido", null, false, false);
    }
}
