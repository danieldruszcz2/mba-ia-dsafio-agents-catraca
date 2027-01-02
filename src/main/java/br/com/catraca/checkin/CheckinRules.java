package br.com.catraca.checkin;

import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.TicketStatus;

/** Regra de R10 numa função pura: a ordem da lista fica só aqui. */
public final class CheckinRules {

    private CheckinRules() {
    }

    /**
     * A primeira situação verdadeira de R10, nesta ordem:
     * <ol>
     *   <li>ingresso ausente ({@code state == null}) ou de outro evento → {@link CheckinOutcome#INVALID};</li>
     *   <li>evento cancelado → {@link CheckinOutcome#EVENT_CANCELLED};</li>
     *   <li>ingresso não {@code CONFIRMED} → {@link CheckinOutcome#NOT_CONFIRMED};</li>
     *   <li>ingresso com {@code checkedInAt} → {@link CheckinOutcome#ALREADY_USED};</li>
     *   <li>senão → {@link CheckinOutcome#ADMITTED} (elegível; quem chama grava o check-in).</li>
     * </ol>
     *
     * @param eventStatus status do evento; com ingresso encontrado, o {@code state.eventStatus()} lido junto
     *                    com ele. Sem ingresso, a linha 1 decide e o valor não importa (pode ser nulo)
     * @param eventId     evento onde o check-in é feito
     * @param state       ingresso encontrado pelo código, ou {@code null} se não há
     */
    public static CheckinOutcome evaluate(EventStatus eventStatus, String eventId, TicketCheckState state) {
        if (state == null || eventId == null || !eventId.equals(state.eventId())) {
            return CheckinOutcome.INVALID;
        }
        if (eventStatus == EventStatus.CANCELLED) {
            return CheckinOutcome.EVENT_CANCELLED;
        }
        if (state.status() != TicketStatus.CONFIRMED) {
            return CheckinOutcome.NOT_CONFIRMED;
        }
        if (state.checkedInAt() != null) {
            return CheckinOutcome.ALREADY_USED;
        }
        return CheckinOutcome.ADMITTED;
    }
}
