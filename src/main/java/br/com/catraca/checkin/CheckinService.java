package br.com.catraca.checkin;

import br.com.catraca.domain.Event;
import br.com.catraca.events.OrganizerEvents;
import java.time.Clock;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Check-in por código (F05.P1, R10). Sem lock do evento: quem libera a entrada é a atualização
 * condicional de {@link CheckinTicketQueries#markCheckedIn}, e o ingresso e o status do evento vêm de
 * uma única instrução ({@link CheckinTicketQueries#findStateByCode}).
 */
@Service
public class CheckinService {

    private static final Logger log = LoggerFactory.getLogger(CheckinService.class);

    private final OrganizerEvents organizerEvents;
    private final CheckinTicketQueries tickets;
    private final Clock clock;

    public CheckinService(OrganizerEvents organizerEvents, CheckinTicketQueries tickets, Clock clock) {
        this.organizerEvents = organizerEvents;
        this.tickets = tickets;
        this.clock = clock;
    }

    /**
     * Check-in do código informado no evento informado.
     * Evento inexistente ou de outro organizador → events.OrganizerEventNotFoundException (404 pela F02),
     * antes de qualquer leitura do código.
     * Thread-safe. Abre a própria transação: chame fora de transação.
     */
    @Transactional
    public CheckinOutcome checkin(Long organizerId, String eventId, String code) {
        // 1. Guarda de propriedade (R13): a exceção propaga e o código nem é olhado.
        Event event = organizerEvents.requireOwned(organizerId, eventId);

        // 2. Normalização (D2); 3. leitura do ingresso e do status do evento numa instrução só.
        String normalized = CheckinCode.normalize(code);
        TicketCheckState state = read(normalized);

        // 4. R10 com o status do evento lido junto com o ingresso (não o da guarda).
        CheckinOutcome outcome = evaluate(event, state);

        // 5. Gravação condicional; 0 linha = outra transação mudou o ingresso: reavalia com leitura nova.
        if (outcome == CheckinOutcome.ADMITTED) {
            int updated = tickets.markCheckedIn(state.id(), clock.instant());
            if (updated != 1) {
                TicketCheckState fresh = read(normalized);
                outcome = evaluate(event, fresh);
                if (outcome == CheckinOutcome.ADMITTED) {
                    // Inalcançável pelas transições da F01 (status não volta a CONFIRMED, checkedInAt não
                    // volta a nulo); por defesa, nunca libera sem ter gravado.
                    outcome = CheckinOutcome.ALREADY_USED;
                }
            }
        }

        // 6. Log sem o código digitado (é a credencial de entrada).
        log.info("Check-in {}: {} ({})", eventId, outcome, state == null ? "sem ingresso" : state.id());
        return outcome;
    }

    /** Código vazio não consulta o banco. */
    private TicketCheckState read(String normalized) {
        if (normalized.isEmpty()) {
            return null;
        }
        return tickets.findStateByCode(normalized).orElse(null);
    }

    private static CheckinOutcome evaluate(Event event, TicketCheckState state) {
        Objects.requireNonNull(event, "event");
        return CheckinRules.evaluate(state == null ? event.getStatus() : state.eventStatus(), event.getId(),
                state);
    }
}
