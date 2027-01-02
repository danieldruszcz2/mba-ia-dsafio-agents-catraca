package br.com.catraca.events;

/**
 * Evento inexistente ou de outro organizador: os dois casos são indistinguíveis por fora (R13).
 * A mensagem não leva o id. Resposta HTTP: 404 pelo events.web.EventErrorAdvice.
 */
public class OrganizerEventNotFoundException extends RuntimeException {

    public OrganizerEventNotFoundException() {
        super("Evento não encontrado");
    }
}
