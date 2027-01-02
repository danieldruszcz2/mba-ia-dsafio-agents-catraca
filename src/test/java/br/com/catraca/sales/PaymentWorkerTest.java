package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Laço do worker: processa até não haver job vencido; erro de um ciclo é registrado sem parar o agendamento. */
@ExtendWith(OutputCaptureExtension.class)
class PaymentWorkerTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");

    @Test
    void processaAteAcabarEUsaORelogio() {
        List<Instant> seen = new ArrayList<>();
        PaymentWorker worker = new PaymentWorker(new FakeProcessor(3, seen, false), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(worker.processDueJobs()).isEqualTo(3);
        assertThat(seen).hasSize(4).containsOnly(NOW);

        Instant explicit = NOW.plusSeconds(60);
        assertThat(worker.processDueJobs(explicit)).isZero();
        assertThat(seen).last().isEqualTo(explicit);
        assertThatThrownBy(() -> worker.processDueJobs(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void tickRegistraOErroESegue(CapturedOutput output) {
        PaymentWorker worker = new PaymentWorker(new FakeProcessor(0, new ArrayList<>(), true),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatCode(worker::tick).doesNotThrowAnyException();
        assertThatCode(worker::tick).doesNotThrowAnyException();
        assertThat(output.getOut()).contains("Falha ao aplicar respostas do gateway");
    }

    /** Processador falso: "processa" N jobs e depois informa que não há mais; ou falha sempre. */
    private static final class FakeProcessor extends PaymentJobProcessor {

        private int remaining;
        private final List<Instant> seen;
        private final boolean fail;

        FakeProcessor(int jobs, List<Instant> seen, boolean fail) {
            super(null, null);
            this.remaining = jobs;
            this.seen = seen;
            this.fail = fail;
        }

        @Override
        public boolean processNext(Instant now) {
            if (fail) {
                throw new IllegalStateException("banco fora do ar (simulado)");
            }
            seen.add(now);
            if (remaining == 0) {
                return false;
            }
            remaining--;
            return true;
        }
    }
}
