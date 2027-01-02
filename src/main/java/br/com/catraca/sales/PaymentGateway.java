package br.com.catraca.sales;

/** Gateway de pagamento: decide o resultado e quando a resposta "chega". */
public interface PaymentGateway {

    /** Decide o resultado e o atraso da resposta. cardNumber já validado (16 dígitos). Não faz I/O. */
    PaymentDecision authorize(String cardNumber);
}
