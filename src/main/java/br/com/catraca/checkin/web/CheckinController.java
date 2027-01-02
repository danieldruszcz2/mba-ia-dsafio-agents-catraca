package br.com.catraca.checkin.web;

import br.com.catraca.checkin.CheckinOutcome;
import br.com.catraca.checkin.CheckinService;
import br.com.catraca.identity.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Check-in pela página de gestão (R04, R10). Só ORGANIZER, pela cadeia web da F01. Os cinco resultados de
 * R10 respondem igual: 302 para a página de gestão, com o resultado no flash (PRG, decisão D3). Evento
 * inexistente ou de outro organizador: a OrganizerEventNotFoundException propaga para o
 * EventErrorAdvice da F02 (404, sem dados do evento).
 */
@Controller
public class CheckinController {

    private final CheckinService checkinService;

    public CheckinController(CheckinService checkinService) {
        this.checkinService = checkinService;
    }

    @PostMapping("/organizador/eventos/{id}/checkin")
    public String checkin(@PathVariable String id,
                          @RequestParam(name = "code", required = false) String code,
                          @AuthenticationPrincipal CurrentUser user,
                          RedirectAttributes flash) {
        CheckinOutcome outcome = checkinService.checkin(user.id(), id, code);   // 404 propaga para a F02
        flash.addFlashAttribute(CheckinSection.FLASH_OUTCOME, outcome);
        return "redirect:/organizador/eventos/{id}";                           // PRG
    }
}
