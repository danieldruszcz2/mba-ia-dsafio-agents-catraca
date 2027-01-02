package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.PaymentOutcome;
import java.time.Duration;
import java.util.LongSummaryStatistics;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Tabela do gateway simulado (PRD, seção 5; spec F03, F03.P2): resultado por final de cartão e
 * faixas de atraso (2,0–4,0 s e 31,0–38,0 s com fator 1), proporcionais ao fator.
 */
@ExtendWith(OutputCaptureExtension.class)
class SimulatedPaymentGatewayTest {

    private static final int DRAWS = 10_000;

    @ParameterizedTest
    @CsvSource({
            "4000000000000001, APPROVE, 2000, 4000",
            "4000000000000002, DECLINE, 2000, 4000",
            "4000000000000003, APPROVE, 31000, 38000",
            "4000000000000004, DECLINE, 31000, 38000",
            "4000000000009999, DECLINE, 2000, 4000",
            "4000000000000000, DECLINE, 2000, 4000",
            "4000000000000005, DECLINE, 2000, 4000",
            "4000000000010001, APPROVE, 2000, 4000",
            "0001000000000002, DECLINE, 2000, 4000"})
    void cadaFinalTemResultadoEFaixa(String card, PaymentOutcome outcome, long minMs, long maxMs) {
        SimulatedPaymentGateway gateway = gateway(1.0, 20270102L);
        LongSummaryStatistics stats = new LongSummaryStatistics();
        for (int i = 0; i < DRAWS; i++) {
            PaymentDecision decision = gateway.authorize(card);
            assertThat(decision.outcome()).isEqualTo(outcome);
            stats.accept(decision.responseDelay().toMillis());
        }
        assertThat(stats.getMin()).isGreaterThanOrEqualTo(minMs);
        assertThat(stats.getMax()).isLessThanOrEqualTo(maxMs);
        // Uniforme na faixa inteira: os extremos sorteados ficam perto dos limites.
        long width = maxMs - minMs;
        assertThat(stats.getMin()).isLessThan(minMs + width / 100);
        assertThat(stats.getMax()).isGreaterThan(maxMs - width / 100);
        assertThat(stats.getAverage()).isBetween(minMs + width * 0.45, minMs + width * 0.55);
    }

    @Test
    void faixasDentroDoPrd() {
        // A escolha da spec (2,0–4,0 s e 31–38 s) cabe nas faixas do PRD (2–5 s e 30–40 s).
        assertThat(SimulatedPaymentGateway.FAST_MIN_MS).isGreaterThanOrEqualTo(2_000);
        assertThat(SimulatedPaymentGateway.FAST_MAX_MS).isLessThanOrEqualTo(5_000);
        assertThat(SimulatedPaymentGateway.SLOW_MIN_MS).isGreaterThanOrEqualTo(30_000);
        assertThat(SimulatedPaymentGateway.SLOW_MAX_MS).isLessThanOrEqualTo(40_000);
    }

    @Test
    void fatorZeroZeraOAtraso() {
        SimulatedPaymentGateway gateway = gateway(0, 1L);
        for (String card : new String[] {"4000000000000001", "4000000000000003", "4000000000000004"}) {
            assertThat(gateway.authorize(card).responseDelay()).isEqualTo(Duration.ZERO);
        }
    }

    @Test
    void fatorPequenoReduzAsFaixasProporcionalmente() {
        SimulatedPaymentGateway gateway = gateway(0.01, 7L);
        for (int i = 0; i < DRAWS; i++) {
            assertThat(gateway.authorize("4000000000000001").responseDelay().toMillis()).isBetween(20L, 40L);
            assertThat(gateway.authorize("4000000000000004").responseDelay().toMillis()).isBetween(310L, 380L);
        }
    }

    @Test
    void mesmaSementeMesmoSorteio() {
        SimulatedPaymentGateway a = gateway(1.0, 42L);
        SimulatedPaymentGateway b = gateway(1.0, 42L);
        for (int i = 0; i < 100; i++) {
            assertThat(a.authorize("4000000000000003")).isEqualTo(b.authorize("4000000000000003"));
        }
    }

    @Test
    void cartaoNaoValidadoERecusado() {
        SimulatedPaymentGateway gateway = gateway(1.0, 1L);
        assertThatThrownBy(() -> gateway.authorize(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gateway.authorize("400000000000001")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gateway.authorize("40000000000000011"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fatorNegativoNaoSobe() {
        assertThatThrownBy(() -> new SimulatedPaymentGateway(new GatewayProperties(-0.5)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void logDeSubida(CapturedOutput output) {
        new SimulatedPaymentGateway(new GatewayProperties(1.0));
        assertThat(output.getOut()).contains("Gateway simulado ativo: fator de atraso 1.0")
                .doesNotContain("atraso reduzido");

        new SimulatedPaymentGateway(new GatewayProperties(0.01));
        assertThat(output.getOut()).contains("Gateway simulado ativo: fator de atraso 0.01")
                .contains("Gateway simulado com atraso reduzido (fator 0.01)");
    }

    private static SimulatedPaymentGateway gateway(double scale, long seed) {
        return new SimulatedPaymentGateway(new GatewayProperties(scale), new SplittableRandom(seed));
    }
}
