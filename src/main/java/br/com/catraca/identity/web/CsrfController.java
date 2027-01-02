package br.com.catraca.identity.web;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Token CSRF da sessão em texto puro, para os scripts de contrato. O valor é o mascarado
 * (XorCsrfTokenRequestAttributeHandler): muda a cada chamada e qualquer um é aceito no POST
 * da mesma sessão. Para visitante, o primeiro acesso cria a sessão.
 */
@RestController
public class CsrfController {

    @GetMapping(value = "/csrf", produces = "text/plain;charset=UTF-8")
    public String csrf(CsrfToken token) {
        return token.getToken();
    }
}
