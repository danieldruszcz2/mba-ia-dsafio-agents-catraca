package br.com.catraca.events.web;

import java.util.Map;

/** Seção pronta para a página de gestão: template e fragmento vêm do bean, data de model(). */
public record RenderedSection(String key, String template, String fragment, Map<String, Object> data) {
}
