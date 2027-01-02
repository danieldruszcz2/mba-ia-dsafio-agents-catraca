package br.com.catraca.sales.web;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventCatalog;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseResult.Accepted;
import br.com.catraca.sales.PurchaseResult.EventNotAvailable;
import br.com.catraca.sales.PurchaseResult.InvalidRequest;
import br.com.catraca.sales.PurchaseResult.SoldOut;
import br.com.catraca.sales.PurchaseService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * Vitrine pública (F03.P3): lista dos eventos à venda, página de cada evento e compra pelo participante.
 * GET públicos e POST só de PARTICIPANT, pela cadeia web da F01 (visitante → 302 /entrar, outro papel ou
 * sem CSRF → 403): o controller não repete a regra. "À venda" e vagas vêm da F02 (EventCatalog,
 * SeatService), fonte única também para a API de parceiros.
 */
@Controller
public class StorefrontController {

    static final String LIST_VIEW = "vitrine/lista";
    static final String EVENT_VIEW = "vitrine/evento";
    static final String UNAVAILABLE_VIEW = "vitrine/evento-indisponivel";
    static final int UNPROCESSABLE = 422;
    static final String INVALID_CARD = "Informe os 16 dígitos do número do cartão, sem espaços.";
    static final String PURCHASE_FAILED = "Não foi possível concluir a compra.";

    private static final Logger log = LoggerFactory.getLogger(StorefrontController.class);

    private final EventCatalog catalog;
    private final SeatService seats;
    private final PurchaseService purchases;

    public StorefrontController(EventCatalog catalog, SeatService seats, PurchaseService purchases) {
        this.catalog = catalog;
        this.seats = seats;
        this.purchases = purchases;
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
     * Compra de um ingresso (R06): aceita → 302 para Meus ingressos com o ingresso novo (sem esperar o
     * gateway); cartão inválido → 422 com a página do evento; fora de venda → 404; sem vaga → 409 com
     * "Ingressos esgotados" no lugar do formulário.
     */
    @PostMapping("/eventos/{id}/comprar")
    public String purchase(@PathVariable String id, @ModelAttribute PurchaseForm form,
                           @AuthenticationPrincipal CurrentUser user, Model model, HttpServletResponse response) {
        PurchaseResult result = purchases.purchase(
                PurchaseCommand.storefront(id, user.id(), user.email(), form.cardNumber()));
        return switch (result) {
            case Accepted accepted -> "redirect:/meus-ingressos?compra=" + accepted.ticketId();
            case InvalidRequest invalid -> invalidRequest(id, invalid, user, model, response);
            case EventNotAvailable notAvailable ->
                    unavailable(model, response, HttpServletResponse.SC_NOT_FOUND, null);
            case SoldOut soldOut -> soldOut(id, user, model, response);
        };
    }

    private String invalidRequest(String id, InvalidRequest invalid, CurrentUser user, Model model,
                                  HttpServletResponse response) {
        String message = INVALID_CARD;
        if (invalid.invalidFields().contains(InvalidRequest.Field.BUYER_EMAIL)) {
            log.warn("Compra recusada: e-mail da conta {} não passou na validação", user.id());
            if (!invalid.invalidFields().contains(InvalidRequest.Field.CARD_NUMBER)) {
                message = PURCHASE_FAILED;
            }
        }
        Optional<Event> event = catalog.findOnSale(id);
        if (event.isEmpty()) {
            return unavailable(model, response, UNPROCESSABLE, message);
        }
        response.setStatus(UNPROCESSABLE);
        return eventPage(model, user, StorefrontEventView.of(event.get(), seats.availableSeats(event.get())), message);
    }

    /** Resposta à tentativa sem vaga: a página com 0 vagas (o que o lock viu) e "Ingressos esgotados". */
    private String soldOut(String id, CurrentUser user, Model model, HttpServletResponse response) {
        Optional<Event> event = catalog.findOnSale(id);
        if (event.isEmpty()) {
            return unavailable(model, response, HttpServletResponse.SC_NOT_FOUND, null);
        }
        response.setStatus(HttpServletResponse.SC_CONFLICT);
        return eventPage(model, user, StorefrontEventView.of(event.get(), 0), null);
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
