package br.com.catraca.domain;

import br.com.catraca.shared.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.domain.Persistable;

/**
 * Evento. Sem associações JPA (organizerId é id simples). Os métodos de domínio repetem as
 * transições do trigger events_guard e lançam IllegalStateException antes de chegar ao banco.
 */
@Entity
@Table(name = "events")
@DynamicUpdate
public class Event implements Persistable<String> {

    @Id
    @Column(name = "id", length = 12)
    private String id;

    @Column(name = "organizer_id", nullable = false, updatable = false)
    private Long organizerId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "venue", nullable = false, length = 120)
    private String venue;

    @Column(name = "capacity", nullable = false)
    private int capacity;

    @Column(name = "price_cents", nullable = false)
    private long priceCents;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private EventStatus status;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Transient
    private boolean newEntity;

    protected Event() {
    }

    /**
     * Novo rascunho: id = Ids.newEventId(), status DRAFT, publishedAt e cancelledAt nulos.
     * Não valida R01/R03 (a F02 valida); nulos → NullPointerException.
     */
    public static Event draft(Long organizerId, String name, Instant startsAt, String venue,
                              int capacity, long priceCents) {
        Event event = new Event();
        event.id = Ids.newEventId();
        event.organizerId = Objects.requireNonNull(organizerId, "organizerId");
        event.name = Objects.requireNonNull(name, "name");
        event.startsAt = Objects.requireNonNull(startsAt, "startsAt");
        event.venue = Objects.requireNonNull(venue, "venue");
        event.capacity = capacity;
        event.priceCents = priceCents;
        event.status = EventStatus.DRAFT;
        event.newEntity = true;
        return event;
    }

    @Override
    public String getId() {
        return id;
    }

    public Long getOrganizerId() {
        return organizerId;
    }

    public String getName() {
        return name;
    }

    public Instant getStartsAt() {
        return startsAt;
    }

    public String getVenue() {
        return venue;
    }

    public int getCapacity() {
        return capacity;
    }

    public long getPriceCents() {
        return priceCents;
    }

    public EventStatus getStatus() {
        return status;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public boolean isCancelled() {
        return status == EventStatus.CANCELLED;
    }

    /** Troca os cinco campos editáveis, sem mudar o status. Em CANCELLED → IllegalStateException. */
    public void edit(String name, Instant startsAt, String venue, int capacity, long priceCents) {
        if (status == EventStatus.CANCELLED) {
            throw new IllegalStateException("Evento cancelado não pode ser editado: " + id);
        }
        this.name = Objects.requireNonNull(name, "name");
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt");
        this.venue = Objects.requireNonNull(venue, "venue");
        this.capacity = capacity;
        this.priceCents = priceCents;
    }

    /** DRAFT → PUBLISHED, publishedAt = at. Outro status → IllegalStateException. */
    public void publish(Instant at) {
        Objects.requireNonNull(at, "at");
        if (status != EventStatus.DRAFT) {
            throw new IllegalStateException("Transição de evento inválida: " + status + " -> PUBLISHED");
        }
        this.status = EventStatus.PUBLISHED;
        this.publishedAt = at;
    }

    /** PUBLISHED → CANCELLED, cancelledAt = at. Outro status → IllegalStateException. */
    public void cancel(Instant at) {
        Objects.requireNonNull(at, "at");
        if (status != EventStatus.PUBLISHED) {
            throw new IllegalStateException("Transição de evento inválida: " + status + " -> CANCELLED");
        }
        this.status = EventStatus.CANCELLED;
        this.cancelledAt = at;
    }

    /** Persistable: id atribuído na aplicação; o save de um rascunho novo faz persist, sem SELECT antes. */
    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.newEntity = false;
    }

    @Override
    public String toString() {
        return "Event[" + id + ", " + status + "]";
    }
}
