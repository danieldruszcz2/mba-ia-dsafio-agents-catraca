package br.com.catraca.checkin;

import static br.com.catraca.checkin.CheckinOutcome.ADMITTED;
import static br.com.catraca.checkin.CheckinOutcome.ALREADY_USED;
import static br.com.catraca.checkin.CheckinOutcome.EVENT_CANCELLED;
import static br.com.catraca.checkin.CheckinOutcome.INVALID;
import static br.com.catraca.checkin.CheckinOutcome.NOT_CONFIRMED;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.EventStatus;
import br.com.catraca.domain.TicketStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * R10 como função pura: tabela-verdade exaustiva de CheckinRules.evaluate (ingresso ausente, de outro
 * evento ou do evento × status do evento × status do ingresso × com e sem checkedInAt) e texto exato
 * das cinco mensagens.
 */
class CheckinRulesTest {

    private static final String EVENT = "evt_aaaaaaaa";
    private static final String OTHER_EVENT = "evt_bbbbbbbb";
    private static final Instant CHECKED_AT = Instant.parse("2026-12-30T15:00:00Z");

    private enum Ticket { ABSENT, OTHER_EVENT, THIS_EVENT }

    /**
     * Oráculo independente: cada linha de R10 avaliada isoladamente (verdadeira ou falsa) e o resultado
     * é a primeira verdadeira, na ordem do PRD.
     */
    private static CheckinOutcome firstTrueLine(Ticket ticket, EventStatus eventStatus, TicketStatus status,
                                                boolean checkedIn) {
        boolean line1 = ticket != Ticket.THIS_EVENT;                  // não existe ou é de outro evento
        boolean line2 = eventStatus == EventStatus.CANCELLED;          // evento cancelado
        boolean line3 = status != TicketStatus.CONFIRMED;              // ingresso não confirmado
        boolean line4 = checkedIn;                                     // já passou pelo check-in
        boolean[] lines = {line1, line2, line3, line4, true};
        CheckinOutcome[] outcomes = {INVALID, EVENT_CANCELLED, NOT_CONFIRMED, ALREADY_USED, ADMITTED};
        for (int i = 0; i < lines.length; i++) {
            if (lines[i]) {
                return outcomes[i];
            }
        }
        throw new AssertionError("inalcançável");
    }

    @Test
    void tabelaVerdadeExaustiva() {
        Map<CheckinOutcome, Integer> counts = new EnumMap<>(CheckinOutcome.class);
        List<String> failures = new ArrayList<>();
        int combinations = 0;
        for (Ticket ticket : Ticket.values()) {
            for (EventStatus eventStatus : EventStatus.values()) {
                for (TicketStatus status : TicketStatus.values()) {
                    for (boolean checkedIn : new boolean[] {false, true}) {
                        TicketCheckState state = switch (ticket) {
                            case ABSENT -> null;
                            case OTHER_EVENT -> state(OTHER_EVENT, status, checkedIn, eventStatus);
                            case THIS_EVENT -> state(EVENT, status, checkedIn, eventStatus);
                        };
                        CheckinOutcome expected = firstTrueLine(ticket, eventStatus, status, checkedIn);
                        CheckinOutcome actual = CheckinRules.evaluate(eventStatus, EVENT, state);
                        if (actual != expected) {
                            failures.add(ticket + "/" + eventStatus + "/" + status + "/checkedIn=" + checkedIn
                                    + ": " + actual + " (esperado " + expected + ")");
                        }
                        counts.merge(actual, 1, Integer::sum);
                        combinations++;
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
        assertThat(combinations).isEqualTo(3 * 3 * 5 * 2);
        // Contagens da tabela: 60 inválidos (ausente e de outro evento), 10 no evento cancelado,
        // 16 não confirmados, 2 já usados e 2 liberados (confirmado sem check-in em rascunho e publicado).
        assertThat(counts).containsEntry(INVALID, 60).containsEntry(EVENT_CANCELLED, 10)
                .containsEntry(NOT_CONFIRMED, 16).containsEntry(ALREADY_USED, 2).containsEntry(ADMITTED, 2);
    }

    @Test
    void linha1IngressoAusenteOuDeOutroEventoVenceTudo() {
        for (EventStatus eventStatus : EventStatus.values()) {
            assertThat(CheckinRules.evaluate(eventStatus, EVENT, null)).isEqualTo(INVALID);
        }
        assertThat(CheckinRules.evaluate(null, EVENT, null)).as("sem ingresso, o status do evento não importa")
                .isEqualTo(INVALID);
        // Código de outro evento num evento cancelado: 1 antes de 2.
        assertThat(CheckinRules.evaluate(EventStatus.CANCELLED, EVENT,
                state(OTHER_EVENT, TicketStatus.CONFIRMED, false, EventStatus.CANCELLED))).isEqualTo(INVALID);
        // Código já usado de outro evento: 1 antes de 4.
        assertThat(CheckinRules.evaluate(EventStatus.PUBLISHED, EVENT,
                state(OTHER_EVENT, TicketStatus.CONFIRMED, true, EventStatus.PUBLISHED))).isEqualTo(INVALID);
        assertThat(CheckinRules.evaluate(EventStatus.PUBLISHED, null,
                state(EVENT, TicketStatus.CONFIRMED, false, EventStatus.PUBLISHED))).isEqualTo(INVALID);
    }

    @Test
    void linha2EventoCanceladoVenceOsStatusDoIngresso() {
        for (TicketStatus status : TicketStatus.values()) {
            for (boolean checkedIn : new boolean[] {false, true}) {
                assertThat(CheckinRules.evaluate(EventStatus.CANCELLED, EVENT,
                        state(EVENT, status, checkedIn, EventStatus.CANCELLED)))
                        .as("%s checkedIn=%s", status, checkedIn).isEqualTo(EVENT_CANCELLED);
            }
        }
    }

    @Test
    void linhas3a5NoEventoPublicado() {
        assertThat(evaluatePublished(TicketStatus.PENDING, false)).isEqualTo(NOT_CONFIRMED);
        assertThat(evaluatePublished(TicketStatus.DECLINED, false)).isEqualTo(NOT_CONFIRMED);
        assertThat(evaluatePublished(TicketStatus.CANCELLED, false)).isEqualTo(NOT_CONFIRMED);
        assertThat(evaluatePublished(TicketStatus.REFUNDED, true)).as("3 antes de 4").isEqualTo(NOT_CONFIRMED);
        assertThat(evaluatePublished(TicketStatus.CONFIRMED, true)).isEqualTo(ALREADY_USED);
        assertThat(evaluatePublished(TicketStatus.CONFIRMED, false)).isEqualTo(ADMITTED);
    }

    @Test
    void mensagensExatasDoPrd() {
        assertThat(CheckinOutcome.values()).as("ordem de R10")
                .containsExactly(INVALID, EVENT_CANCELLED, NOT_CONFIRMED, ALREADY_USED, ADMITTED);
        assertThat(INVALID.message()).isEqualTo("Ingresso inválido para este evento")
                .isEqualTo("Ingresso inv\u00e1lido para este evento");
        assertThat(EVENT_CANCELLED.message()).isEqualTo("Evento cancelado");
        assertThat(NOT_CONFIRMED.message()).isEqualTo("Ingresso não confirmado")
                .isEqualTo("Ingresso n\u00e3o confirmado");
        assertThat(ALREADY_USED.message()).isEqualTo("Ingresso já utilizado")
                .isEqualTo("Ingresso j\u00e1 utilizado");
        assertThat(ADMITTED.message()).isEqualTo("Entrada liberada");
    }

    private static CheckinOutcome evaluatePublished(TicketStatus status, boolean checkedIn) {
        return CheckinRules.evaluate(EventStatus.PUBLISHED, EVENT,
                state(EVENT, status, checkedIn, EventStatus.PUBLISHED));
    }

    private static TicketCheckState state(String eventId, TicketStatus status, boolean checkedIn,
                                          EventStatus eventStatus) {
        return new TicketCheckState("tkt_cccccccc", eventId, status, checkedIn ? CHECKED_AT : null, eventStatus);
    }
}
