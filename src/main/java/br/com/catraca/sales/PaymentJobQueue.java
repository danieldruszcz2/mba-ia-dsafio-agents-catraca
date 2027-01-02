package br.com.catraca.sales;

import br.com.catraca.domain.PaymentJob;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fila durável de respostas do gateway (tabela payment_jobs). Cada job vencido é pego por um único
 * processador ({@code FOR UPDATE SKIP LOCKED}); o lock dura a transação do PaymentJobProcessor.
 */
@Repository
public class PaymentJobQueue {

    private static final String NEXT_DUE = """
            SELECT * FROM payment_jobs
            WHERE processed_at IS NULL AND due_at <= :now
            ORDER BY due_at
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /** Próximo job vencido e ainda não processado, travado nesta transação; vazio se não houver livre. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PaymentJob> lockNextDue(Instant now) {
        @SuppressWarnings("unchecked")
        List<PaymentJob> jobs = entityManager.createNativeQuery(NEXT_DUE, PaymentJob.class)
                .setParameter("now", now)
                .getResultList();
        return jobs.stream().findFirst();
    }

    /** processedAt = now (PaymentJob.markProcessed), gravado no commit da mesma transação. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markProcessed(PaymentJob job, Instant now) {
        job.markProcessed(now);
        entityManager.flush();
    }
}
