package br.com.catraca.identity.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Área do organizador (/organizador): destino do login do organizador e do link da navegação.
 * O link "Meus eventos" leva à lista da F02 (/organizador/eventos). Só ORGANIZER (cadeia web).
 */
@Controller
public class OrganizerHomeController {

    @GetMapping("/organizador")
    public String home() {
        return "identity/organizador";
    }
}
