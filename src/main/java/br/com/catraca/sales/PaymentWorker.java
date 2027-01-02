package br.com.catraca.sales;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Worker assíncrono do gateway simulado (F03.P2): a cada 200 ms aplica as respostas vencidas
 * (jobs com dueAt <= agora), uma transação por job. Os jobs são persistidos junto com o ingresso,
 * então sobrevivem a um reinício: os vencidos são aplicados no primeiro ciclo depois da subida.
 */
@Component
public class PaymentWorker {

    private static final Logger log = LoggerFactory.getLogger(PaymentWorker.class);

    private final PaymentJobProcessor processor;
    private final Clock clock;

    public PaymentWorker(PaymentJobProcessor processor, Clock clock) {
        this.processor = processor;
        this.clock = clock;
    }

    /** Roda a cada 200 ms (fixedDelay); processa todos os jobs vencidos e registra erros sem parar. */
    @Scheduled(fixedDelay = 200)
    public void tick() {
        try {
            processDueJobs();
        } catch (RuntimeException e) {
            log.error("Falha ao aplicar respostas do gateway; nova tentativa no próximo ciclo", e);
        }
    }

    /** Processa todos os jobs com dueAt <= clock.instant(). Retorna quantos processou. */
    public int processDueJobs() {
        return processDueJobs(clock.instant());
    }

    /** Igual, com "agora" explícito: para testes (F03 e F07) aplicarem jobs futuros de forma determinística. */
    public int processDueJobs(Instant now) {
        Objects.requireNonNull(now, "now");
        int processed = 0;
        while (processor.processNext(now)) {
            processed++;
        }
        return processed;
    }
}
