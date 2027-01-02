package br.com.catraca.sales;

import br.com.catraca.domain.PaymentOutcome;
import java.time.Duration;
import java.util.Objects;
import java.util.Random;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Gateway simulado do modo padrão (PRD, seção 5), pelo final do cartão (4 últimos dígitos):
 * <pre>
 * 0001 → APPROVE, 2,0–4,0 s     0003 → APPROVE, 31,0–38,0 s
 * 0002 → DECLINE, 2,0–4,0 s     0004 → DECLINE, 31,0–38,0 s
 * qualquer outro → DECLINE, 2,0–4,0 s
 * </pre>
 * O atraso é sorteado de forma uniforme, em milissegundos (limites inclusivos), e multiplicado pelo
 * fator {@code catraca.gateway.delay-scale} (1 no modo padrão; só os testes reduzem).
 * Não guarda nem registra o número do cartão.
 */
@Component
public class SimulatedPaymentGateway implements PaymentGateway {

    static final long FAST_MIN_MS = 2_000;
    static final long FAST_MAX_MS = 4_000;
    static final long SLOW_MIN_MS = 31_000;
    static final long SLOW_MAX_MS = 38_000;

    private static final Logger log = LoggerFactory.getLogger(SimulatedPaymentGateway.class);

    private final double delayScale;
    private final RandomGenerator random;

    /** Usado pelo Spring. java.util.Random é thread-safe (compras simultâneas). */
    @Autowired
    public SimulatedPaymentGateway(GatewayProperties properties) {
        this(properties, new Random());
        log.info("Gateway simulado ativo: fator de atraso {}", delayScale);
        if (delayScale != 1.0) {
            log.warn("Gateway simulado com atraso reduzido (fator {}): só para testes; o modo padrão usa 1.0",
                    delayScale);
        }
    }

    /** Testes (semente fixa). */
    SimulatedPaymentGateway(GatewayProperties properties, RandomGenerator random) {
        this.delayScale = Objects.requireNonNull(properties, "properties").delayScale();
        this.random = Objects.requireNonNull(random, "random");
    }

    @Override
    public PaymentDecision authorize(String cardNumber) {
        if (cardNumber == null || cardNumber.length() != 16) {
            throw new IllegalArgumentException("Cartão não validado (esperava 16 dígitos)");
        }
        return switch (cardNumber.substring(12)) {
            case "0001" -> decision(PaymentOutcome.APPROVE, FAST_MIN_MS, FAST_MAX_MS);
            case "0002" -> decision(PaymentOutcome.DECLINE, FAST_MIN_MS, FAST_MAX_MS);
            case "0003" -> decision(PaymentOutcome.APPROVE, SLOW_MIN_MS, SLOW_MAX_MS);
            case "0004" -> decision(PaymentOutcome.DECLINE, SLOW_MIN_MS, SLOW_MAX_MS);
            default -> decision(PaymentOutcome.DECLINE, FAST_MIN_MS, FAST_MAX_MS);
        };
    }

    double delayScale() {
        return delayScale;
    }

    private PaymentDecision decision(PaymentOutcome outcome, long minMs, long maxMs) {
        long drawnMs = random.nextLong(minMs, maxMs + 1);
        return new PaymentDecision(outcome, Duration.ofMillis(Math.round(drawnMs * delayScale)));
    }
}
