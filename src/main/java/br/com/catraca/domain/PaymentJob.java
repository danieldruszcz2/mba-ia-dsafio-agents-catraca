package br.com.catraca.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/** Pagamento agendado de um ingresso (um por ingresso). */
@Entity
@Table(name = "payment_jobs")
public class PaymentJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ticket_id", nullable = false, updatable = false, length = 12)
    private String ticketId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, updatable = false, length = 10)
    private PaymentOutcome outcome;

    @Column(name = "due_at", nullable = false, updatable = false)
    private Instant dueAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected PaymentJob() {
    }

    public static PaymentJob schedule(String ticketId, PaymentOutcome outcome, Instant dueAt) {
        PaymentJob job = new PaymentJob();
        job.ticketId = Objects.requireNonNull(ticketId, "ticketId");
        job.outcome = Objects.requireNonNull(outcome, "outcome");
        job.dueAt = Objects.requireNonNull(dueAt, "dueAt");
        return job;
    }

    public Long getId() {
        return id;
    }

    public String getTicketId() {
        return ticketId;
    }

    public PaymentOutcome getOutcome() {
        return outcome;
    }

    public Instant getDueAt() {
        return dueAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public boolean isProcessed() {
        return processedAt != null;
    }

    /** Já processado → IllegalStateException. */
    public void markProcessed(Instant at) {
        Objects.requireNonNull(at, "at");
        if (processedAt != null) {
            throw new IllegalStateException("Job de pagamento já processado: " + id);
        }
        this.processedAt = at;
    }
}
