package br.com.catraca.sales.web;

/**
 * Formulário de compra da vitrine (D5): só o número do cartão; o e-mail é o da conta. O valor vai cru
 * para o PurchaseService (sem trim nem remoção de espaços) e nunca é devolvido à página.
 */
public record PurchaseForm(String cardNumber) {
}
