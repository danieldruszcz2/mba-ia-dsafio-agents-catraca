package br.com.catraca.partner.web;

import br.com.catraca.partner.PartnerError;
import br.com.catraca.partner.PartnerErrors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * As rotas do contrato fixo da API de parceiros (PRD, seção 6). A chave já foi verificada pela cadeia
 * da F04. Toda resposta sai por ResponseEntity com Content-Type application/json (D7).
 */
@RestController
@RequestMapping("/api/partner")
public class PartnerApiController {

    /** Qualquer outra rota ou método sob /api/partner/** (já autenticado) → 404 not_found (D3). */
    @RequestMapping("/**")
    public ResponseEntity<PartnerError> notFound() {
        return PartnerErrors.entity(404, PartnerErrors.NOT_FOUND);
    }
}
