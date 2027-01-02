package br.com.catraca.checkin.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.checkin.CheckinOutcome;
import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.events.web.ManagementContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Seção de check-in como ManagementSection: key, ordem, template, appliesTo em todos os status e model(). */
class CheckinSectionTest {

    private static final Instant NOW = Instant.parse("2026-12-30T15:00:00Z");

    private final CheckinSection section = new CheckinSection();

    @Test
    void keyOrdemTemplateEFragmentoReservados() {
        assertThat(section.key()).isEqualTo("checkin");
        assertThat(section.order()).isEqualTo(200);
        assertThat(section.template()).isEqualTo("checkin/secao");
        assertThat(section.fragment()).isEqualTo("secao");
    }

    @Test
    void apareceEmRascunhoPublicadoECancelado() {
        Event event = draft();
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(section.appliesTo(context(event, Map.of()))).isTrue();
        event.publish(NOW);
        assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(section.appliesTo(context(event, Map.of()))).isTrue();
        event.cancel(NOW);
        assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(section.appliesTo(context(event, Map.of()))).isTrue();
    }

    @Test
    void modelTraduzOFlashNaMensagemExata() {
        Event event = draft();
        Map<String, Object> data = section.model(context(event, Map.of("checkinOutcome", CheckinOutcome.ADMITTED)));
        assertThat(data).containsEntry("eventId", event.getId()).containsEntry("message", "Entrada liberada");

        for (CheckinOutcome outcome : CheckinOutcome.values()) {
            assertThat(section.model(context(event, Map.of("checkinOutcome", outcome))))
                    .containsEntry("message", outcome.message());
        }
    }

    @Test
    void semFlashAMensagemENula() {
        Event event = draft();
        Map<String, Object> data = section.model(context(event, Map.of()));
        assertThat(data).containsEntry("eventId", event.getId()).containsEntry("message", null);

        Map<String, Object> other = new HashMap<>();
        other.put("checkinOutcome", "Entrada liberada"); // só o enum vale
        other.put("testeAMensagem", CheckinOutcome.ADMITTED);
        assertThat(section.model(context(event, other))).containsEntry("message", null);
    }

    private static Event draft() {
        return Event.draft(1L, "Show", NOW.plusSeconds(86_400), "Bar", 5, 10000);
    }

    private static ManagementContext context(Event event, Map<String, Object> attributes) {
        return new ManagementContext(event, null, attributes);
    }
}
