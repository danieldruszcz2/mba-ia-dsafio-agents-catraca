package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.events.OrganizerEvents;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;

/**
 * Monta a página de gestão. Usado pelo GET da F02 e por POSTs de outras features que queiram
 * responder com a própria página (ex.: check-in exibindo a mensagem).
 */
@Component
public class ManagementPage {

    public static final String VIEW = "events/gestao";

    private final OrganizerEvents organizerEvents;
    private final SeatService seats;
    private final ManagementSections sections;

    public ManagementPage(OrganizerEvents organizerEvents, SeatService seats, ManagementSections sections) {
        this.organizerEvents = organizerEvents;
        this.seats = seats;
        this.sections = sections;
    }

    /**
     * 1) organizerEvents.requireOwned(organizer.id(), eventId) → 404 se não for dono;
     * 2) model "event" = resumo do evento (ManagedEventView);
     * 3) ManagementContext com cópia do model atual; model "managementSections" = sections.render(ctx);
     * 4) devolve VIEW.
     * Quem chama define o status HTTP, se não for 200 (ex.: response.setStatus(422)).
     */
    @Transactional(readOnly = true)
    public String render(CurrentUser organizer, String eventId, Model model) {
        Objects.requireNonNull(organizer, "organizer");
        Objects.requireNonNull(model, "model");
        Event event = organizerEvents.requireOwned(organizer.id(), eventId);
        model.addAttribute("event", ManagedEventView.of(event, seats.occupiedSeats(event.getId()),
                seats.availableSeats(event)));
        ManagementContext context = new ManagementContext(event, organizer,
                Collections.unmodifiableMap(new LinkedHashMap<>(model.asMap())));
        model.addAttribute("managementSections", sections.render(context));
        return VIEW;
    }
}
