package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventForm;
import br.com.catraca.events.EventService;
import br.com.catraca.events.EventValidationException;
import br.com.catraca.events.FieldViolation;
import br.com.catraca.identity.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Área do organizador da F02 (/organizador/eventos/**). Só ORGANIZER, pela cadeia web da F01.
 * Sucesso de criar = 302 para a página de gestão (PRG); formulário inválido = 422 com o formulário,
 * os valores digitados e uma mensagem por campo.
 */
@Controller
@RequestMapping("/organizador/eventos")
public class OrganizerEventController {

    static final String LIST_VIEW = "events/lista";
    static final String FORM_VIEW = "events/form";
    static final int UNPROCESSABLE = 422;

    private final EventService eventService;

    public OrganizerEventController(EventService eventService) {
        this.eventService = eventService;
    }

    @InitBinder("form")
    void allowOnlyEventFields(WebDataBinder binder) {
        binder.setAllowedFields("name", "startsAt", "venue", "capacity", "price");
    }

    /** Meus eventos: só os do organizador logado, em todos os status, por data de início. */
    @GetMapping
    public String list(@AuthenticationPrincipal CurrentUser user, Model model) {
        model.addAttribute("events", eventService.listOwned(user.id()).stream().map(EventListItem::of).toList());
        return LIST_VIEW;
    }

    @GetMapping("/novo")
    public String newEvent(Model model) {
        return form(model, new EventForm(), null);
    }

    @PostMapping
    public String create(@ModelAttribute("form") EventForm form, BindingResult binding,
                         @AuthenticationPrincipal CurrentUser user, Model model, HttpServletResponse response) {
        try {
            Event event = eventService.create(user.id(), form);
            return "redirect:/organizador/eventos/" + event.getId();
        } catch (EventValidationException e) {
            reject(binding, e);
            response.setStatus(UNPROCESSABLE);
            return form(model, form, null);
        }
    }

    /** Formulário de criação (eventId nulo) ou de edição. */
    static String form(Model model, EventForm form, String eventId) {
        model.addAttribute("form", form);
        model.addAttribute("editing", eventId != null);
        model.addAttribute("formAction", eventId == null ? "/organizador/eventos" : "/organizador/eventos/" + eventId
                + "/editar");
        model.addAttribute("cancelHref", eventId == null ? "/organizador/eventos" : "/organizador/eventos/" + eventId);
        return FORM_VIEW;
    }

    static void reject(BindingResult binding, EventValidationException e) {
        for (FieldViolation violation : e.violations()) {
            binding.rejectValue(violation.field(), "event." + violation.field() + ".invalid", violation.message());
        }
    }
}
