package br.com.catraca.identity.web;

import br.com.catraca.identity.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Página de login. O POST /entrar é do Spring Security. */
@Controller
public class LoginController {

    @GetMapping("/entrar")
    public String entrar(@AuthenticationPrincipal CurrentUser user) {
        if (user != null) {
            return "redirect:/";
        }
        return "identity/entrar";
    }
}
