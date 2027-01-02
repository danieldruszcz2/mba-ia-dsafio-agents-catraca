package br.com.catraca.events.web;

import java.util.Map;

/**
 * Ponto de extensão da página de gestão (F02.P4). Outras features (check-in, painel, cancelamento)
 * registram um @Component no próprio pacote e um template em templates/&lt;pacote&gt;/secao.html, sem
 * editar arquivos da F02. Keys e ordens reservadas: painel = 100, checkin = 200, cancelamento = 900.
 */
public interface ManagementSection {

    /** Identificador único e estável, no formato [a-z0-9-]+. Vira o id HTML "secao-{key}". */
    String key();

    /** Posição na página: menor primeiro; empate → ordem alfabética de key. */
    int order();

    /** Template Thymeleaf, sem extensão, relativo a templates/ (ex.: "checkin/secao"). */
    String template();

    /** Nome do th:fragment dentro do template. */
    default String fragment() {
        return "secao";
    }

    /** Se a seção aparece para este evento e este organizador (ex.: cancelamento só em PUBLISHED). */
    default boolean appliesTo(ManagementContext context) {
        return true;
    }

    /**
     * Dados da seção. O fragmento lê esses dados na variável local `secao`.
     * Pode conter valores nulos (use HashMap; Map.of não aceita null). Somente leitura: roda em transação readOnly.
     * Com open-in-view=false, a renderização acontece fora da transação: devolva dados prontos (valores simples ou DTOs).
     */
    Map<String, Object> model(ManagementContext context);
}
