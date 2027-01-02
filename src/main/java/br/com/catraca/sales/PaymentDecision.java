package br.com.catraca.sales;

import br.com.catraca.domain.PaymentOutcome;
import java.time.Duration;
import java.util.Objects;

/** Resultado do gateway e o atraso até a resposta ser aplicada (dueAt = compra + responseDelay). */
public record PaymentDecision(PaymentOutcome outcome, Duration responseDelay) {

    public PaymentDecision {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(responseDelay, "responseDelay");
        if (responseDelay.isNegative()) {
            throw new IllegalArgumentException("Atraso negativo: " + responseDelay);
        }
    }
}
