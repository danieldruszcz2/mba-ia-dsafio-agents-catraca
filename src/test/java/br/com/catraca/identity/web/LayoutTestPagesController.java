package br.com.catraca.identity.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Só de teste (src/test): página mínima que usa o layout, para conferir a navegação por papel. */
@Controller
public class LayoutTestPagesController {

    @GetMapping("/teste/layout")
    public String layout() {
        return "teste/layout";
    }
}
