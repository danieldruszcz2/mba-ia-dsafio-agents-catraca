package br.com.catraca.sales;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.PaymentJob;
import br.com.catraca.domain.PaymentJobRepository;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketRepository;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventCatalog;
import br.com.catraca.events.SeatService;
import br.com.catraca.sales.PurchaseResult.Accepted;
import br.com.catraca.sales.PurchaseResult.EventNotAvailable;
import br.com.catraca.sales.PurchaseResult.InvalidRequest;
import br.com.catraca.sales.PurchaseResult.SoldOut;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serviço de compra único para todos os canais (F03.P1). Nesta ordem, a primeira condição verdadeira
 * define o resultado: entrada inválida → evento fora de venda → sem vaga → compra aceita.
 * <p>
 * R07: o evento é travado ({@code EventCatalog.findOnSaleForUpdate} → {@code SELECT … FOR UPDATE},
 * primeira carga do evento na transação), as vagas são contadas sob o lock e o ingresso e o job de
 * pagamento são inseridos na mesma transação. Compras do mesmo evento ficam serializadas, então as
 * vagas ocupadas nunca passam da lotação, por qualquer canal.
 */
@Service
public class PurchaseService {

    /** Tentativas de código novo quando o sorteado já existe. */
    static final int MAX_CODE_ATTEMPTS = 5;

    private static final Logger log = LoggerFactory.getLogger(PurchaseService.class);

    private final PurchaseValidator validator;
    private final EventCatalog eventCatalog;
    private final SeatService seatService;
    private final PaymentGateway paymentGateway;
    private final TicketRepository tickets;
    private final SalesTicketRepository salesTickets;
    private final PaymentJobRepository paymentJobs;
    private final TicketCodeSource codes;
    private final Clock clock;

    public PurchaseService(PurchaseValidator validator, EventCatalog eventCatalog, SeatService seatService,
                           PaymentGateway paymentGateway, TicketRepository tickets, SalesTicketRepository salesTickets,
                           PaymentJobRepository paymentJobs, TicketCodeSource codes, Clock clock) {
        this.validator = validator;
        this.eventCatalog = eventCatalog;
        this.seatService = seatService;
        this.paymentGateway = paymentGateway;
        this.tickets = tickets;
        this.salesTickets = salesTickets;
        this.paymentJobs = paymentJobs;
        this.codes = codes;
        this.clock = clock;
    }

    /** Thread-safe. Chame fora de transação própria: o lock do evento dura só esta transação. */
    @Transactional
    public PurchaseResult purchase(PurchaseCommand command) {
        Objects.requireNonNull(command, "command");

        // 1. Validação: sem tocar no banco (vale mesmo com evento inexistente ou esgotado).
        Set<InvalidRequest.Field> invalid = validator.invalidFields(command);
        if (!invalid.isEmpty()) {
            return new InvalidRequest(invalid);
        }

        // 2. Lock + "à venda" numa chamada só (F02); nenhuma carga do evento antes dela.
        String eventId = command.eventId();
        if (eventId == null || eventId.isBlank()) {
            return new EventNotAvailable(eventId);
        }
        Optional<Event> onSale = eventCatalog.findOnSaleForUpdate(eventId);
        if (onSale.isEmpty()) {
            return new EventNotAvailable(eventId);
        }
        Event event = onSale.get();

        // 3. Vagas contadas sob o lock (R05, R07).
        if (seatService.availableSeats(event) <= 0) {
            return new SoldOut(eventId);
        }

        // 4. Resultado e atraso do gateway (sem I/O); só os 4 últimos dígitos são gravados.
        PaymentDecision decision = paymentGateway.authorize(command.cardNumber());

        // 5. Ingresso pendente com código único e o preço vigente, lido sob o lock (R03).
        Instant now = clock.instant();
        Ticket ticket = tickets.saveAndFlush(Ticket.pending(event.getId(), uniqueCode(), event.getPriceCents(),
                command.channel(), command.participantId(), command.buyerEmail(), command.cardLast4(), now));

        // 6. Pagamento agendado, no mesmo commit do ingresso.
        paymentJobs.save(PaymentJob.schedule(ticket.getId(), decision.outcome(), now.plus(decision.responseDelay())));

        log.info("Compra aceita: ingresso {} do evento {} pelo canal {} (cartão final {})", ticket.getId(),
                event.getId(), command.channel(), command.cardLast4());
        return new Accepted(ticket.getId(), ticket.getCode(), event.getId(), TicketStatus.PENDING,
                ticket.getPriceCents());
    }

    /** Código que ainda não existe; depois de MAX_CODE_ATTEMPTS colisões, IllegalStateException. */
    private String uniqueCode() {
        for (int attempt = 1; attempt <= MAX_CODE_ATTEMPTS; attempt++) {
            String code = codes.nextCode();
            if (!salesTickets.existsByCode(code)) {
                return code;
            }
            log.warn("Código de ingresso já existente (tentativa {} de {}); sorteando outro", attempt,
                    MAX_CODE_ATTEMPTS);
        }
        throw new IllegalStateException("Não foi possível gerar um código de ingresso único em "
                + MAX_CODE_ATTEMPTS + " tentativas");
    }
}
