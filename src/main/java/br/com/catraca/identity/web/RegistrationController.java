package br.com.catraca.identity.web;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.identity.RegistrationForm;
import br.com.catraca.identity.RegistrationResult;
import br.com.catraca.identity.RegistrationService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

/** Cadastro de participante: GET/POST /cadastro. Inválido → 422 com o formulário; válido → /entrar?cadastrado. */
@Controller
public class RegistrationController {

    static final String VIEW = "identity/cadastro";

    private final RegistrationService registrationService;

    public RegistrationController(RegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @InitBinder("form")
    void allowedFields(WebDataBinder binder) {
        binder.setAllowedFields("name", "email", "password");
    }

    @GetMapping("/cadastro")
    public String form(@AuthenticationPrincipal CurrentUser user, Model model) {
        if (user != null) {
            return "redirect:/";
        }
        model.addAttribute("form", new RegistrationForm());
        model.addAttribute("errors", Map.of());
        return VIEW;
    }

    @PostMapping("/cadastro")
    public String register(@AuthenticationPrincipal CurrentUser user, @ModelAttribute("form") RegistrationForm form,
                           Model model, HttpServletResponse response) {
        if (user != null) {
            return "redirect:/";
        }
        RegistrationResult result = registrationService.register(form);
        if (result.success()) {
            return "redirect:/entrar?cadastrado";
        }
        form.setPassword(null);
        model.addAttribute("errors", result.errors());
        response.setStatus(422);
        return VIEW;
    }
}
