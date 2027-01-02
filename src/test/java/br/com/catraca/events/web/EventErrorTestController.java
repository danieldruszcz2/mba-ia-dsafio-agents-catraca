package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.events.EventCancelledException;
import br.com.catraca.events.OrganizerEventNotFoundException;
import br.com.catraca.events.OrganizerEvents;
import br.com.catraca.identity.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Só de teste (src/test): controller de "outra feature" que deixa as exceções da F02 propagarem,
 * para provar as respostas do EventErrorAdvice global.
 */
@Controller
public class EventErrorTestController {

    private final OrganizerEvents organizerEvents;

    public EventErrorTestController(OrganizerEvents organizerEvents) {
        this.organizerEvents = organizerEvents;
    }

    @GetMapping("/organizador/teste-eventos/nao-encontrado")
    public String notFound() {
        throw new OrganizerEventNotFoundException();
    }

    @GetMapping("/organizador/teste-eventos/{id}/cancelado")
    public String cancelled(@PathVariable String id) {
        throw new EventCancelledException(id);
    }

    /** Guarda real: 200 com o nome para o dono; a exceção propaga para os outros. */
    @GetMapping("/organizador/teste-eventos/{id}/dono")
    @ResponseBody
    public String owned(@PathVariable String id, @AuthenticationPrincipal CurrentUser user) {
        Event event = organizerEvents.requireOwned(user.id(), id);
        return "dono de " + event.getName();
    }
}
