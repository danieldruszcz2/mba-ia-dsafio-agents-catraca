package br.com.catraca.sales;

import br.com.catraca.domain.PaymentJob;
import br.com.catraca.domain.PaymentOutcome;
import br.com.catraca.domain.TicketStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processa UM job de pagamento por transação (spec F03, F03.P2):
 * <ol>
 *   <li>pega o próximo job vencido com {@code FOR UPDATE SKIP LOCKED};</li>
 *   <li>aplica o resultado só se o ingresso ainda estiver PENDING ({@code UPDATE … WHERE status = 'PENDING'});</li>
 *   <li>marca o job como processado, tenha o ingresso mudado ou não.</li>
 * </ol>
 * A transação trava um job e, no máximo, um ingresso, nunca o evento: não forma ciclo de lock com a
 * compra nem com o cancelamento (F07). Se falhar, as duas mudanças voltam e o job continua na fila.
 */
@Component
public class PaymentJobProcessor {

    private static final Logger log = LoggerFactory.getLogger(PaymentJobProcessor.class);

    private final PaymentJobQueue queue;
    private final SalesTicketRepository tickets;

    public PaymentJobProcessor(PaymentJobQueue queue, SalesTicketRepository tickets) {
        this.queue = queue;
        this.tickets = tickets;
    }

    /** Processa o próximo job com dueAt <= now. false se não havia job vencido livre. */
    @Transactional
    public boolean processNext(Instant now) {
        Objects.requireNonNull(now, "now");
        Optional<PaymentJob> next = queue.lockNextDue(now);
        if (next.isEmpty()) {
            return false;
        }
        PaymentJob job = next.get();
        TicketStatus target = job.getOutcome() == PaymentOutcome.APPROVE ? TicketStatus.CONFIRMED
                : TicketStatus.DECLINED;
        int changed = tickets.applyIfPending(job.getTicketId(), target);
        queue.markProcessed(job, now);
        if (changed == 1) {
            log.info("Resposta do gateway aplicada: {} PENDING -> {}", job.getTicketId(), target);
        } else {
            String current = tickets.findStatusById(job.getTicketId()).map(Enum::name).orElse("inexistente");
            log.info("Resposta do gateway ignorada: {} não está pendente ({})", job.getTicketId(), current);
        }
        return true;
    }
}
