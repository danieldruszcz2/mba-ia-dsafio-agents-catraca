package br.com.catraca.checkin;

/**
 * Resultado do check-in: um valor por linha de R10 (PRD), na ordem, com a mensagem exata exibida na
 * página de gestão. A primeira situação verdadeira vence ({@link CheckinRules#evaluate}).
 */
public enum CheckinOutcome {
    INVALID("Ingresso inválido para este evento"),   // R10, ordem 1
    EVENT_CANCELLED("Evento cancelado"),             // R10, ordem 2
    NOT_CONFIRMED("Ingresso não confirmado"),        // R10, ordem 3
    ALREADY_USED("Ingresso já utilizado"),           // R10, ordem 4
    ADMITTED("Entrada liberada");                    // R10, ordem 5

    private final String message;

    CheckinOutcome(String message) {
        this.message = message;
    }

    /** Texto exato do PRD (R10), exibido na página de gestão. */
    public String message() {
        return message;
    }
}
