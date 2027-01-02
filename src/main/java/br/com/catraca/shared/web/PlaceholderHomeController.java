package br.com.catraca.shared.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Vitrine provisória em GET /. Repasse explícito à F03: a F03 APAGA este arquivo e o template
 * inicio-provisorio.html e mapeia a vitrine em GET / (senão a subida falha por mapeamento ambíguo).
 */
@Controller
public class PlaceholderHomeController {

    @GetMapping("/")
    public String home() {
        return "inicio-provisorio";
    }
}
