package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.events.EventCancelledException;
import br.com.catraca.events.EventForm;
import br.com.catraca.events.EventService;
import br.com.catraca.events.EventValidationException;
import br.com.catraca.events.FieldViolation;
import br.com.catraca.events.OrganizerEvents;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Área do organizador da F02 (/organizador/eventos/**). Só ORGANIZER, pela cadeia web da F01.
 * Sucesso de criar, editar e publicar = 302 para a página de gestão (PRG); formulário inválido = 422
 * com o formulário, os valores digitados e uma mensagem por campo. Evento inexistente ou de outro
 * organizador = 404 e evento cancelado = 409, pelo EventErrorAdvice.
 */
@Controller
@RequestMapping("/organizador/eventos")
public class OrganizerEventController {

    static final String LIST_VIEW = "events/lista";
    static final String FORM_VIEW = "events/form";
    static final int UNPROCESSABLE = 422;

    private final EventService eventService;
    private final OrganizerEvents organizerEvents;
    private final ManagementPage managementPage;

    public OrganizerEventController(EventService eventService, OrganizerEvents organizerEvents,
                                    ManagementPage managementPage) {
        this.eventService = eventService;
        this.organizerEvents = organizerEvents;
        this.managementPage = managementPage;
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

    /** Página de gestão do evento (R04): resumo, ações da F02 e seções das outras features. */
    @GetMapping("/{id}")
    public String manage(@PathVariable String id, @AuthenticationPrincipal CurrentUser user, Model model) {
        return managementPage.render(user, id, model);
    }

    /** Formulário de edição pré-preenchido. 404 se não for dono; 409 se cancelado. */
    @GetMapping("/{id}/editar")
    public String editForm(@PathVariable String id, @AuthenticationPrincipal CurrentUser user, Model model) {
        Event event = organizerEvents.requireOwned(user.id(), id);
        if (event.getStatus() == EventStatus.CANCELLED) {
            throw new EventCancelledException(event.getId());
        }
        return form(model, EventForm.of(event), event.getId());
    }

    /** Edição: 404 → 409 → 422, nessa ordem (EventService.update). */
    @PostMapping("/{id}/editar")
    public String edit(@PathVariable String id, @ModelAttribute("form") EventForm form, BindingResult binding,
                       @AuthenticationPrincipal CurrentUser user, Model model, HttpServletResponse response) {
        try {
            Event event = eventService.update(user.id(), id, form);
            return "redirect:/organizador/eventos/" + event.getId();
        } catch (EventValidationException e) {
            reject(binding, e);
            response.setStatus(UNPROCESSABLE);
            return form(model, form, id);
        }
    }

    /** Publicação: rascunho vira publicado; publicado fica igual. 404 / 409. */
    @PostMapping("/{id}/publicar")
    public String publish(@PathVariable String id, @AuthenticationPrincipal CurrentUser user) {
        Event event = eventService.publish(user.id(), id);
        return "redirect:/organizador/eventos/" + event.getId();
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
