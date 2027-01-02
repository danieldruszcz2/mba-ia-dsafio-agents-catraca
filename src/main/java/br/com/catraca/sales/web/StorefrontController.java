package br.com.catraca.sales.web;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventCatalog;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Vitrine pública (F03.P3): lista dos eventos à venda e página de cada evento. Rotas públicas pela
 * cadeia web da F01. "À venda" e vagas vêm da F02 (EventCatalog, SeatService), fonte única também
 * para a API de parceiros.
 */
@Controller
public class StorefrontController {

    static final String LIST_VIEW = "vitrine/lista";
    static final String EVENT_VIEW = "vitrine/evento";
    static final String UNAVAILABLE_VIEW = "vitrine/evento-indisponivel";

    private final EventCatalog catalog;
    private final SeatService seats;

    public StorefrontController(EventCatalog catalog, SeatService seats) {
        this.catalog = catalog;
        this.seats = seats;
    }

    /** Eventos à venda na ordem do catálogo, com as vagas de todos numa consulta só. */
    @GetMapping("/")
    public String list(Model model) {
        List<Event> onSale = catalog.listOnSale();
        Map<String, Integer> available = seats.availableSeats(onSale);
        model.addAttribute("events", onSale.stream()
                .map(event -> StorefrontEventView.of(event, available.getOrDefault(event.getId(), 0)))
                .toList());
        return LIST_VIEW;
    }

    /** Página do evento à venda; fora de venda (inexistente, rascunho, cancelado) → 404 sem nenhum dado. */
    @GetMapping("/eventos/{id}")
    public String event(@PathVariable String id, @AuthenticationPrincipal CurrentUser user, Model model,
                        HttpServletResponse response) {
        Optional<Event> event = catalog.findOnSale(id);
        if (event.isEmpty()) {
            return unavailable(model, response, HttpServletResponse.SC_NOT_FOUND, null);
        }
        return eventPage(model, user, StorefrontEventView.of(event.get(), seats.availableSeats(event.get())), null);
    }

    /**
     * Página do evento. Formulário se, e só se, há vaga e quem vê não é organizador; "Ingressos esgotados"
     * se, e só se, não há vaga; aviso de D4 se, e só se, há um organizador logado.
     */
    static String eventPage(Model model, CurrentUser user, StorefrontEventView event, String purchaseError) {
        boolean organizer = user != null && user.isOrganizer();
        model.addAttribute("event", event);
        model.addAttribute("showForm", !event.soldOut() && !organizer);
        model.addAttribute("soldOut", event.soldOut());
        model.addAttribute("organizerNotice", organizer);
        model.addAttribute("purchaseError", purchaseError);
        return EVENT_VIEW;
    }

    /** Página sem nenhum dado do evento, com o status dado (404; 422 quando o cartão era inválido). */
    static String unavailable(Model model, HttpServletResponse response, int status, String purchaseError) {
        response.setStatus(status);
        model.addAttribute("purchaseError", purchaseError);
        return UNAVAILABLE_VIEW;
    }
}
