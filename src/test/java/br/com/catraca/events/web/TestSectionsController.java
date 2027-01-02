package br.com.catraca.events.web;

import br.com.catraca.events.OrganizerEvents;
import br.com.catraca.identity.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Só de teste (src/test): as duas formas de resposta de uma rota POST de seção (regra 5 da F02.P4):
 * PRG com flash e render direto com ManagementPage.render.
 */
@Controller
public class TestSectionsController {

    private final OrganizerEvents organizerEvents;
    private final ManagementPage managementPage;

    public TestSectionsController(OrganizerEvents organizerEvents, ManagementPage managementPage) {
        this.organizerEvents = organizerEvents;
        this.managementPage = managementPage;
    }

    @PostMapping("/organizador/eventos/{id}/teste-flash")
    public String flash(@PathVariable String id, @RequestParam(defaultValue = "Mensagem do flash") String message,
                        @AuthenticationPrincipal CurrentUser user, RedirectAttributes flash) {
        organizerEvents.requireOwned(user.id(), id);
        flash.addFlashAttribute(TestSections.FLASH_A, message);
        return "redirect:/organizador/eventos/" + id;
    }

    @PostMapping("/organizador/eventos/{id}/teste-render")
    public String render(@PathVariable String id, @RequestParam String value, @AuthenticationPrincipal CurrentUser user,
                         Model model, HttpServletResponse response) {
        model.addAttribute(TestSections.ATTRIBUTE_B, value);
        response.setStatus(422);
        return managementPage.render(user, id, model);
    }
}
