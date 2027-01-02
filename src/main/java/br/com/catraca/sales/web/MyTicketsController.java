package br.com.catraca.sales.web;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.MyTicketView;
import br.com.catraca.sales.SalesTicketRepository;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Meus ingressos (F03.P4, R09): todos os ingressos do participante logado, de qualquer status e evento,
 * do mais recente para o mais antigo. Só PARTICIPANT, pela cadeia web da F01.
 */
@Controller
public class MyTicketsController {

    static final String VIEW = "vitrine/meus-ingressos";

    private final SalesTicketRepository tickets;

    public MyTicketsController(SalesTicketRepository tickets) {
        this.tickets = tickets;
    }

    /** ?compra={ticketId} de um ingresso do próprio participante mostra o aviso de compra recebida. */
    @GetMapping("/meus-ingressos")
    public String list(@AuthenticationPrincipal CurrentUser user,
                       @RequestParam(name = "compra", required = false) String purchasedTicketId, Model model) {
        List<MyTicketView> mine = tickets.findMyTickets(user.id());
        boolean notice = purchasedTicketId != null
                && mine.stream().anyMatch(t -> t.ticketId().equals(purchasedTicketId));
        model.addAttribute("tickets", mine);
        model.addAttribute("purchaseNotice", notice);
        return VIEW;
    }
}
