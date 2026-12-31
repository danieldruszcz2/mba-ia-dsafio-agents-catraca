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
import java.util.regex.Pattern;
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.domain.Persistable;

/**
 * Ingresso. Sem associações JPA (eventId e participantId são ids simples). Os métodos de domínio
 * repetem as transições do trigger tickets_guard e lançam IllegalStateException antes do banco.
 */
@Entity
@Table(name = "tickets")
@DynamicUpdate
public class Ticket implements Persistable<String> {

    private static final Pattern LAST4 = Pattern.compile("^[0-9]{4}$");

    @Id
    @Column(name = "id", length = 12)
    private String id;

    @Column(name = "event_id", nullable = false, updatable = false, length = 12)
    private String eventId;

    @Column(name = "code", nullable = false, updatable = false, length = 8)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TicketStatus status;

    @Column(name = "price_cents", nullable = false, updatable = false)
    private long priceCents;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, updatable = false, length = 20)
    private TicketChannel channel;

    @Column(name = "participant_id", updatable = false)
    private Long participantId;

    @Column(name = "buyer_email", nullable = false, updatable = false, length = 254)
    private String buyerEmail;

    @Column(name = "card_last4", nullable = false, updatable = false, length = 4)
    private String cardLast4;

    @Column(name = "checked_in_at")
    private Instant checkedInAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Transient
    private boolean newEntity;

    protected Ticket() {
    }

    /**
     * Ingresso novo PENDING, id = Ids.newTicketId(). participantId obrigatório em STOREFRONT
     * e nulo em PARTNER_API (senão IllegalArgumentException). cardLast4 = 4 dígitos.
     */
    public static Ticket pending(String eventId, String code, long priceCents, TicketChannel channel,
                                 Long participantId, String buyerEmail, String cardLast4,
                                 Instant createdAt) {
        Objects.requireNonNull(channel, "channel");
        if (channel == TicketChannel.STOREFRONT && participantId == null) {
            throw new IllegalArgumentException("Ingresso da vitrine exige participante");
        }
        if (channel == TicketChannel.PARTNER_API && participantId != null) {
            throw new IllegalArgumentException("Ingresso de parceiro não tem participante");
        }
        if (cardLast4 == null || !LAST4.matcher(cardLast4).matches()) {
            throw new IllegalArgumentException("cardLast4 deve ter 4 dígitos: " + cardLast4);
        }
        Ticket ticket = new Ticket();
        ticket.id = Ids.newTicketId();
        ticket.eventId = Objects.requireNonNull(eventId, "eventId");
        ticket.code = Objects.requireNonNull(code, "code");
        ticket.status = TicketStatus.PENDING;
        ticket.priceCents = priceCents;
        ticket.channel = channel;
        ticket.participantId = participantId;
        ticket.buyerEmail = Objects.requireNonNull(buyerEmail, "buyerEmail");
        ticket.cardLast4 = cardLast4;
        ticket.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        ticket.newEntity = true;
        return ticket;
    }

    @Override
    public String getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public String getCode() {
        return code;
    }

    public TicketStatus getStatus() {
        return status;
    }

    /** Sem setter: imutável (R03, R12). */
    public long getPriceCents() {
        return priceCents;
    }

    public TicketChannel getChannel() {
        return channel;
    }

    public Long getParticipantId() {
        return participantId;
    }

    public String getBuyerEmail() {
        return buyerEmail;
    }

    public String getCardLast4() {
        return cardLast4;
    }

    public Instant getCheckedInAt() {
        return checkedInAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public boolean isCheckedIn() {
        return checkedInAt != null;
    }

    /** PENDING → CONFIRMED. */
    public void confirm() {
        transition(TicketStatus.PENDING, TicketStatus.CONFIRMED);
    }

    /** PENDING → DECLINED. */
    public void decline() {
        transition(TicketStatus.PENDING, TicketStatus.DECLINED);
    }

    /** PENDING → CANCELLED. */
    public void cancel() {
        transition(TicketStatus.PENDING, TicketStatus.CANCELLED);
    }

    /** CONFIRMED → REFUNDED (mantém o checkedInAt, se houver). */
    public void refund() {
        transition(TicketStatus.CONFIRMED, TicketStatus.REFUNDED);
    }

    /** Exige CONFIRMED e checkedInAt nulo. */
    public void checkIn(Instant at) {
        Objects.requireNonNull(at, "at");
        if (status != TicketStatus.CONFIRMED) {
            throw new IllegalStateException("Check-in exige ingresso confirmado: " + status);
        }
        if (checkedInAt != null) {
            throw new IllegalStateException("Ingresso já passou pelo check-in: " + id);
        }
        this.checkedInAt = at;
    }

    private void transition(TicketStatus from, TicketStatus to) {
        if (status != from) {
            throw new IllegalStateException("Transição de ingresso inválida: " + status + " -> " + to);
        }
        this.status = to;
    }

    /** Persistable: id atribuído na aplicação; o save de um ingresso novo faz persist, sem SELECT antes. */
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
        return "Ticket[" + id + ", " + status + "]";
    }
}
