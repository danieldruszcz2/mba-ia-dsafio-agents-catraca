package br.com.catraca.events.web;

import br.com.catraca.events.EventCancelledException;
import br.com.catraca.events.OrganizerEventNotFoundException;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.identity.web.CurrentUserAdvice;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Respostas HTTP das exceções da F02, para qualquer controller (inclusive os de F05, F06 e F07).
 * Views de @ExceptionHandler não passam pelos @ModelAttribute do advice da F01: os handlers repõem
 * o CurrentUser com o mesmo nome de atributo, para o layout mostrar a navegação do organizador.
 */
@ControllerAdvice
public class EventErrorAdvice {

    public static final String NOT_FOUND_VIEW = "events/nao-encontrado";
    public static final String CANCELLED_VIEW = "events/cancelado";

    /** 404 sem nenhum dado do evento, nem o id (R13). */
    @ExceptionHandler(OrganizerEventNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String notFound(@AuthenticationPrincipal CurrentUser user, Model model) {
        model.addAttribute(CurrentUserAdvice.MODEL_ATTRIBUTE, user);
        return NOT_FOUND_VIEW;
    }

    /** 409 com a mensagem e o link para a página de gestão do evento (do próprio organizador). */
    @ExceptionHandler(EventCancelledException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String cancelled(EventCancelledException exception, @AuthenticationPrincipal CurrentUser user,
                            Model model) {
        model.addAttribute(CurrentUserAdvice.MODEL_ATTRIBUTE, user);
        model.addAttribute("cancelledEventId", exception.eventId());
        return CANCELLED_VIEW;
    }
}
