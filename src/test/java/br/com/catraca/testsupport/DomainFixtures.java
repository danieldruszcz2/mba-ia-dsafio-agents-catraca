package br.com.catraca.testsupport;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventRepository;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.PaymentJob;
import br.com.catraca.domain.PaymentJobRepository;
import br.com.catraca.domain.PaymentOutcome;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketRepository;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.domain.UserRepository;
import br.com.catraca.shared.Ids;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Consumer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dados de domínio direto no banco, comitados. Eventos e ingressos chegam ao status pedido
 * pelas transições que os triggers aceitam (nada de UPDATE proibido): cada passo numa transação.
 */
public class DomainFixtures {

    public static final String EVENT_NAME = "Evento de teste";
    public static final String EVENT_VENUE = "Local de teste";
    public static final int DEFAULT_CAPACITY = 10;
    public static final long DEFAULT_PRICE_CENTS = 10000;
    public static final String PARTNER_BUYER_EMAIL = "parceiro@teste.catraca";
    public static final String CARD_LAST4 = "0001";

    private final EventRepository events;
    private final TicketRepository tickets;
    private final PaymentJobRepository paymentJobs;
    private final UserRepository users;
    private final TransactionTemplate tx;
    private final AdjustableClock clock;

    public DomainFixtures(EventRepository events, TicketRepository tickets, PaymentJobRepository paymentJobs,
                          UserRepository users, PlatformTransactionManager transactionManager, AdjustableClock clock) {
        this.events = events;
        this.tickets = tickets;
        this.paymentJobs = paymentJobs;
        this.users = users;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    // ---------------------------------------------------------------- eventos

    /** DRAFT, nome "Evento de teste", local "Local de teste", startsAt = clock + 30 dias, lotação 10, preço 10000. */
    public Event draftEvent(Long organizerId) {
        return draftEvent(organizerId, DEFAULT_CAPACITY, DEFAULT_PRICE_CENTS);
    }

    public Event draftEvent(Long organizerId, int capacity, long priceCents) {
        Event event = Event.draft(organizerId, EVENT_NAME, clock.instant().plus(Duration.ofDays(30)), EVENT_VENUE,
                capacity, priceCents);
        return inTx(() -> events.save(event));
    }

    /** DRAFT → PUBLISHED (publishedAt = clock). */
    public Event publishedEvent(Long organizerId) {
        return publishedEvent(organizerId, DEFAULT_CAPACITY, DEFAULT_PRICE_CENTS);
    }

    public Event publishedEvent(Long organizerId, int capacity, long priceCents) {
        Event draft = draftEvent(organizerId, capacity, priceCents);
        return updateEvent(draft.getId(), e -> e.publish(clock.instant()));
    }

    /** DRAFT → PUBLISHED → CANCELLED (cancelledAt = clock), em transações separadas. */
    public Event cancelledEvent(Long organizerId, int capacity, long priceCents) {
        Event published = publishedEvent(organizerId, capacity, priceCents);
        return cancel(published.getId());
    }

    /** Evento em qualquer status, pelo caminho acima (DRAFT; DRAFT → PUBLISHED; … → CANCELLED). */
    public Event event(Long organizerId, EventStatus status, int capacity, long priceCents) {
        Objects.requireNonNull(status, "status");
        return switch (status) {
            case DRAFT -> draftEvent(organizerId, capacity, priceCents);
            case PUBLISHED -> publishedEvent(organizerId, capacity, priceCents);
            case CANCELLED -> cancelledEvent(organizerId, capacity, priceCents);
        };
    }

    /**
     * Evento existente PUBLISHED → CANCELLED (cancelledAt = clock). Só o evento: os ingressos
     * ficam como estão (quem simula a F07 estorna/cancela cada um com refund/ticket).
     */
    public Event cancel(String eventId) {
        return updateEvent(eventId, e -> e.cancel(clock.instant()));
    }

    // ---------------------------------------------------------------- ingressos

    /**
     * Ingresso de parceiro (PARTNER_API, sem participante, buyerEmail "parceiro@teste.catraca",
     * cardLast4 "0001", preço = preço atual do evento, código de Ids.newTicketCode()).
     * Nasce PENDING e vai até o status pedido: CONFIRMED, DECLINED e CANCELLED a partir de
     * PENDING; REFUNDED passando por CONFIRMED.
     */
    public Ticket ticket(String eventId, TicketStatus status) {
        return ticket(eventId, status, currentPrice(eventId));
    }

    /** Igual, com preço explícito (ex.: ingresso comprado antes de uma mudança de preço). */
    public Ticket ticket(String eventId, TicketStatus status, long priceCents) {
        return ticket(eventId, status, TicketChannel.PARTNER_API, null, priceCents, false);
    }

    /**
     * Forma completa: qualquer status, canal e preço. participantId obrigatório em STOREFRONT
     * (buyerEmail = e-mail da conta) e nulo em PARTNER_API. checkedIn = true exige CONFIRMED ou
     * REFUNDED: o check-in é marcado em CONFIRMED e, para REFUNDED, o estorno vem depois,
     * mantendo o checkedInAt (como no cancelamento real da F07).
     */
    public Ticket ticket(String eventId, TicketStatus status, TicketChannel channel,
                         Long participantId, long priceCents, boolean checkedIn) {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(channel, "channel");
        if (checkedIn && status != TicketStatus.CONFIRMED && status != TicketStatus.REFUNDED) {
            throw new IllegalArgumentException("checkedIn exige CONFIRMED ou REFUNDED: " + status);
        }
        String buyerEmail;
        if (channel == TicketChannel.STOREFRONT) {
            if (participantId == null) {
                throw new IllegalArgumentException("Ingresso da vitrine exige participantId");
            }
            buyerEmail = users.findById(participantId)
                    .orElseThrow(() -> new IllegalArgumentException("Conta inexistente: " + participantId))
                    .getEmail();
        } else {
            if (participantId != null) {
                throw new IllegalArgumentException("Ingresso de parceiro não tem participantId");
            }
            buyerEmail = PARTNER_BUYER_EMAIL;
        }

        Ticket pending = Ticket.pending(eventId, Ids.newTicketCode(), priceCents, channel, participantId, buyerEmail,
                CARD_LAST4, clock.instant());
        Ticket ticket = inTx(() -> tickets.save(pending));
        String id = ticket.getId();
        switch (status) {
            case PENDING -> { }
            case CONFIRMED -> ticket = updateTicket(id, Ticket::confirm);
            case DECLINED -> ticket = updateTicket(id, Ticket::decline);
            case CANCELLED -> ticket = updateTicket(id, Ticket::cancel);
            case REFUNDED -> ticket = updateTicket(id, Ticket::confirm);
        }
        if (checkedIn) {
            ticket = checkIn(id);
        }
        if (status == TicketStatus.REFUNDED) {
            ticket = refund(id);
        }
        return ticket;
    }

    /** Ingresso da vitrine (STOREFRONT) do participante, buyerEmail = e-mail da conta. */
    public Ticket storefrontTicket(String eventId, Long participantId, TicketStatus status) {
        return ticket(eventId, status, TicketChannel.STOREFRONT, participantId, currentPrice(eventId), false);
    }

    /** CONFIRMED com checkedInAt = clock. */
    public Ticket checkedInTicket(String eventId) {
        return ticket(eventId, TicketStatus.CONFIRMED, TicketChannel.PARTNER_API, null, currentPrice(eventId), true);
    }

    /**
     * Marca o check-in (checkedInAt = clock) num ingresso existente CONFIRMED e sem check-in;
     * senão IllegalStateException.
     */
    public Ticket checkIn(String ticketId) {
        return updateTicket(ticketId, t -> t.checkIn(clock.instant()));
    }

    /** Ingresso existente CONFIRMED → REFUNDED, mantendo o checkedInAt, se houver. */
    public Ticket refund(String ticketId) {
        return updateTicket(ticketId, Ticket::refund);
    }

    /** Job de pagamento ainda não processado. */
    public PaymentJob paymentJob(String ticketId, PaymentOutcome outcome, Instant dueAt) {
        PaymentJob job = PaymentJob.schedule(ticketId, outcome, dueAt);
        return inTx(() -> paymentJobs.save(job));
    }

    // ---------------------------------------------------------------- apoio

    private long currentPrice(String eventId) {
        return events.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Evento inexistente: " + eventId))
                .getPriceCents();
    }

    private Event updateEvent(String eventId, Consumer<Event> change) {
        return inTx(() -> {
            Event event = events.findById(eventId)
                    .orElseThrow(() -> new IllegalArgumentException("Evento inexistente: " + eventId));
            change.accept(event);
            return events.saveAndFlush(event);
        });
    }

    private Ticket updateTicket(String ticketId, Consumer<Ticket> change) {
        return inTx(() -> {
            Ticket ticket = tickets.findById(ticketId)
                    .orElseThrow(() -> new IllegalArgumentException("Ingresso inexistente: " + ticketId));
            change.accept(ticket);
            return tickets.saveAndFlush(ticket);
        });
    }

    private <T> T inTx(java.util.function.Supplier<T> work) {
        return tx.execute(status -> work.get());
    }
}
