package br.com.catraca.events;

import java.util.Objects;

/**
 * Evento cancelado não pode ser editado nem publicado (R11). Resposta HTTP: 409 pelo
 * events.web.EventErrorAdvice, view events/cancelado.
 */
public class EventCancelledException extends RuntimeException {

    private final String eventId;

    /** Público: a F07 lança a mesma exceção ao tentar cancelar um evento já cancelado (mesmo 409 e mesma view). */
    public EventCancelledException(String eventId) {
        super("Evento cancelado: " + eventId);
        this.eventId = Objects.requireNonNull(eventId, "eventId");
    }

    public String eventId() {
        return eventId;
    }
}
