package br.com.catraca.events.web;

import br.com.catraca.domain.Event;
import br.com.catraca.identity.CurrentUser;
import java.util.Map;

/**
 * event: o evento já verificado como do organizador (requireOwned).
 * organizer: o organizador logado.
 * attributes: cópia somente leitura do model da requisição antes das seções. Inclui flash attributes
 *             de um redirect e atributos postos por quem chamou ManagementPage.render.
 */
public record ManagementContext(Event event, CurrentUser organizer, Map<String, Object> attributes) {
}
