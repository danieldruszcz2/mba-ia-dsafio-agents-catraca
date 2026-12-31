package br.com.catraca.identity.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Só de teste (src/test): rota que lança exceção, para provar a página de erro 500. */
@Controller
public class FailingTestPagesController {

    public static final String SECRET = "detalhe-interno-que-nao-pode-vazar";

    @GetMapping("/teste/falha")
    public String falha() {
        throw new IllegalStateException(SECRET);
    }
}
