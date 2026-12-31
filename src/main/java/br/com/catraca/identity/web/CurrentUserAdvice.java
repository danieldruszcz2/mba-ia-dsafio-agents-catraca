package br.com.catraca.identity.web;

import br.com.catraca.identity.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Põe o usuário logado no model de toda requisição de controller, com o nome reservado
 * {@code currentUser} (visitante → null). Views de @ExceptionHandler não passam por aqui:
 * quem as renderiza põe o CurrentUser no model com o mesmo nome.
 */
@ControllerAdvice
public class CurrentUserAdvice {

    public static final String MODEL_ATTRIBUTE = "currentUser";

    @ModelAttribute(MODEL_ATTRIBUTE)
    public CurrentUser currentUser(@AuthenticationPrincipal CurrentUser user) {
        return user;
    }
}
