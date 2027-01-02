package br.com.catraca.dashboard.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.com.catraca.dashboard.DashboardService;
import br.com.catraca.dashboard.DashboardSummary;
import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.events.web.ManagementContext;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Seção "painel" (F06.P1 b) sem Spring: registro na página de gestão e dados do fragmento. */
class DashboardSectionTest {

    private static final Instant AT = Instant.parse("2026-12-30T15:00:00Z");

    private final DashboardService service = mock(DashboardService.class);
    private final DashboardSection section = new DashboardSection(service);

    @Test
    void registroNaPaginaDeGestao() {
        assertThat(section.key()).isEqualTo("painel");
        assertThat(section.order()).isEqualTo(100);
        assertThat(section.template()).isEqualTo("dashboard/secao");
        assertThat(section.fragment()).isEqualTo("secao");
    }

    @ParameterizedTest
    @EnumSource(EventStatus.class)
    void apareceEmTodosOsStatusDoEvento(EventStatus status) {
        assertThat(section.appliesTo(context(event(status)))).as(status.name()).isTrue();
    }

    @Test
    void modelComOsSeisValoresCrusEReceitaFormatada() {
        Event event = event(EventStatus.PUBLISHED);
        when(service.summary(event.getId())).thenReturn(new DashboardSummary(3, 1, 2, 0, 35_000L, 4));

        Map<String, Object> model = section.model(context(event));

        verify(service).summary(event.getId());
        assertThat(model).containsOnly(
                Map.entry("confirmados", 3),
                Map.entry("pendentes", 1),
                Map.entry("checkins", 2),
                Map.entry("vagasDisponiveis", 0),
                Map.entry("receita", "R$ 350,00"),
                Map.entry("estornados", 4));
    }

    @Test
    void numerosCrusSemSeparadorDeMilhar() {
        Event event = event(EventStatus.PUBLISHED);
        when(service.summary(event.getId())).thenReturn(new DashboardSummary(1000, 2500, 1000, 12345, 0L, 1001));

        Map<String, Object> model = section.model(context(event));

        assertThat(String.valueOf(model.get("confirmados"))).isEqualTo("1000");
        assertThat(String.valueOf(model.get("pendentes"))).isEqualTo("2500");
        assertThat(String.valueOf(model.get("checkins"))).isEqualTo("1000");
        assertThat(String.valueOf(model.get("vagasDisponiveis"))).isEqualTo("12345");
        assertThat(String.valueOf(model.get("estornados"))).isEqualTo("1001");
    }

    @Test
    void receitaComEspacoComumInclusiveZeroEMilhar() {
        assertThat(revenue(35_000L)).isEqualTo("R$ 350,00");
        assertThat(revenue(0L)).isEqualTo("R$ 0,00");
        assertThat(revenue(123_456L)).isEqualTo("R$ 1.234,56");
        for (long cents : new long[] {35_000L, 0L, 123_456L}) {
            String text = revenue(cents);
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            assertThat(bytes[2]).as("espaço comum (0x20) depois de R$ em %s", text).isEqualTo((byte) ' ');
            for (int i = 0; i + 1 < bytes.length; i++) {
                assertThat(bytes[i] == (byte) 0xC2 && bytes[i + 1] == (byte) 0xA0)
                        .as("bytes 0xC2 0xA0 (U+00A0) em %s", text).isFalse();
            }
            assertThat(text).doesNotContain("\u00A0").startsWith("R$ ");
        }
    }

    // ---------------------------------------------------------------- apoio

    private String revenue(long cents) {
        Event event = event(EventStatus.PUBLISHED);
        when(service.summary(event.getId())).thenReturn(new DashboardSummary(0, 0, 0, 0, cents, 0));
        return (String) section.model(context(event)).get("receita");
    }

    private static Event event(EventStatus status) {
        Event event = Event.draft(1L, "Show", Instant.parse("2030-12-06T00:00:00Z"), "Bar", 5, 10000);
        if (status != EventStatus.DRAFT) {
            event.publish(AT);
        }
        if (status == EventStatus.CANCELLED) {
            event.cancel(AT);
        }
        return event;
    }

    private static ManagementContext context(Event event) {
        return new ManagementContext(event, null, Map.of());
    }
}
