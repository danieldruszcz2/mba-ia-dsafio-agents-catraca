package br.com.catraca.partner.web;

import br.com.catraca.partner.PartnerError;
import br.com.catraca.partner.PartnerErrors;
import br.com.catraca.partner.PartnerEventQuery;
import br.com.catraca.partner.PartnerEventResponse;
import br.com.catraca.partner.PartnerPurchaseRequest;
import br.com.catraca.partner.PartnerPurchaseResponse;
import br.com.catraca.partner.PartnerTicketQuery;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseResult.Accepted;
import br.com.catraca.sales.PurchaseResult.EventNotAvailable;
import br.com.catraca.sales.PurchaseResult.InvalidRequest;
import br.com.catraca.sales.PurchaseResult.SoldOut;
import br.com.catraca.sales.PurchaseService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * As rotas do contrato fixo da API de parceiros (PRD, seção 6). A chave já foi verificada pela cadeia
 * da F04. Toda resposta sai por ResponseEntity com Content-Type application/json (D7): o Spring não
 * negocia pelo Accept e nunca responde 406.
 */
@RestController
@RequestMapping("/api/partner")
public class PartnerApiController {

    private final PartnerEventQuery partnerEventQuery;
    private final PurchaseService purchaseService;
    private final PartnerTicketQuery partnerTicketQuery;

    public PartnerApiController(PartnerEventQuery partnerEventQuery, PurchaseService purchaseService,
                                PartnerTicketQuery partnerTicketQuery) {
        this.partnerEventQuery = partnerEventQuery;
        this.purchaseService = purchaseService;
        this.partnerTicketQuery = partnerTicketQuery;
    }

    /** 200 com partnerEventQuery.listOnSale(). */
    @GetMapping("/events")
    public ResponseEntity<List<PartnerEventResponse>> events() {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(partnerEventQuery.listOnSale());
    }

    /**
     * 1) PartnerPurchaseRequest.from(body) → InvalidPartnerRequestException vira 422 (advice);
     * 2) purchaseService.purchase(PurchaseCommand.partner(eventId, req.buyerEmail(), req.cardNumber())),
     *    sem transação própria em volta (o lock do evento dura só a transação da F03);
     * 3) switch exaustivo sobre o PurchaseResult.
     * Sem "consumes": Content-Type errado é detectado na leitura do corpo, já com este handler escolhido,
     * e cai no advice da F04.
     */
    @PostMapping("/events/{eventId}/purchases")
    public ResponseEntity<?> purchase(@PathVariable String eventId, @RequestBody JsonNode body) {
        PartnerPurchaseRequest request = PartnerPurchaseRequest.from(body);
        PurchaseResult result = purchaseService.purchase(
                PurchaseCommand.partner(eventId, request.buyerEmail(), request.cardNumber()));
        return switch (result) {
            case Accepted accepted -> ResponseEntity.status(HttpStatus.ACCEPTED)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(PartnerPurchaseResponse.of(accepted));
            case InvalidRequest invalid -> PartnerErrors.entity(422, PartnerErrors.INVALID_REQUEST);
            case EventNotAvailable notAvailable -> PartnerErrors.entity(404, PartnerErrors.EVENT_NOT_AVAILABLE);
            case SoldOut soldOut -> PartnerErrors.entity(409, PartnerErrors.SOLD_OUT);
        };
    }

    /** 200 com o ingresso (qualquer canal); vazio → 404 ticket_not_found (D9: o formato do id não é validado). */
    @GetMapping("/tickets/{ticketId}")
    public ResponseEntity<?> ticket(@PathVariable String ticketId) {
        return partnerTicketQuery.find(ticketId)
                .<ResponseEntity<?>>map(ticket -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                        .body(ticket))
                .orElseGet(() -> PartnerErrors.entity(404, PartnerErrors.TICKET_NOT_FOUND));
    }

    /** Qualquer outra rota ou método sob /api/partner/** (já autenticado) → 404 not_found (D3). */
    @RequestMapping("/**")
    public ResponseEntity<PartnerError> notFound() {
        return PartnerErrors.entity(404, PartnerErrors.NOT_FOUND);
    }
}
