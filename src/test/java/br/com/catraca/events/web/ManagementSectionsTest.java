package br.com.catraca.events.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Registro das seções da página de gestão (F02.P4): validação na subida, ordem e appliesTo. */
class ManagementSectionsTest {

    private static final Event EVENT = Event.draft(1L, "Show", Instant.parse("2030-12-06T00:00:00Z"), "Bar", 5,
            10000);
    private static final ManagementContext CONTEXT = new ManagementContext(EVENT, null, Map.of());

    @Test
    void ordenaPorOrderEDepoisPorKey() {
        ManagementSections sections = new ManagementSections(List.of(
                section("cancelamento", 900), section("checkin", 200), section("painel", 100),
                section("b-extra", 200), section("a-extra", 200)));

        assertThat(sections.render(CONTEXT)).extracting(RenderedSection::key)
                .containsExactly("painel", "a-extra", "b-extra", "checkin", "cancelamento");
        assertThat(sections.keys()).containsExactly("painel", "a-extra", "b-extra", "checkin", "cancelamento");
    }

    @Test
    void semSecoesRenderizaListaVazia() {
        assertThat(new ManagementSections(List.of()).render(CONTEXT)).isEmpty();
    }

    @Test
    void keyDuplicadaLancaIllegalState() {
        assertThatThrownBy(() -> new ManagementSections(List.of(section("checkin", 200), section("checkin", 300))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("duplicada").hasMessageContaining(
                        "checkin");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Checkin", "check in", "check_in", "seção", "secao/x", " checkin"})
    void keyForaDoFormatoLancaIllegalState(String key) {
        assertThatThrownBy(() -> new ManagementSections(List.of(section(key, 100))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("[a-z0-9-]+");
    }

    @Test
    void keyNulaLancaIllegalState() {
        assertThatThrownBy(() -> new ManagementSections(List.of(section(null, 100))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keysValidas() {
        assertThat(new ManagementSections(List.of(section("a", 1), section("painel-2", 2), section("9-x", 3))).keys())
                .containsExactly("a", "painel-2", "9-x");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void templateVazioLancaIllegalState(String template) {
        assertThatThrownBy(() -> new ManagementSections(List.of(new FakeSection("x", 1, template, "secao",
                c -> true, c -> Map.of())))).isInstanceOf(IllegalStateException.class).hasMessageContaining("template");
        assertThatThrownBy(() -> new ManagementSections(List.of(new FakeSection("x", 1, null, "secao",
                c -> true, c -> Map.of())))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void appliesToFalsoOmiteASecaoEModelNaoEChamado() {
        List<String> called = new ArrayList<>();
        ManagementSections sections = new ManagementSections(List.of(
                new FakeSection("visivel", 1, "t/v", "secao", c -> true, c -> {
                    called.add("visivel");
                    return Map.of("x", 1);
                }),
                new FakeSection("oculta", 2, "t/o", "secao", c -> false, c -> {
                    called.add("oculta");
                    return Map.of();
                })));

        assertThat(sections.render(CONTEXT)).extracting(RenderedSection::key).containsExactly("visivel");
        assertThat(called).containsExactly("visivel");
    }

    @Test
    void renderLevaTemplateFragmentoEDadosComNulos() {
        Map<String, Object> data = new HashMap<>();
        data.put("eventId", EVENT.getId());
        data.put("message", null);
        ManagementSections sections = new ManagementSections(List.of(
                new FakeSection("com-dados", 1, "pacote/secao", "bloco", c -> true, c -> data),
                new FakeSection("sem-dados", 2, "pacote/outra", "secao", c -> true, c -> null)));

        List<RenderedSection> rendered = sections.render(CONTEXT);

        assertThat(rendered.get(0)).satisfies(s -> {
            assertThat(s.template()).isEqualTo("pacote/secao");
            assertThat(s.fragment()).isEqualTo("bloco");
            assertThat(s.data()).containsEntry("eventId", EVENT.getId()).containsEntry("message", null);
        });
        assertThat(rendered.get(1).data()).isEmpty();
        assertThat(rendered.get(1).fragment()).isEqualTo("secao");
        assertThatThrownBy(() -> rendered.get(0).data().put("y", 2)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void contextoRecebidoPelaSecao() {
        List<ManagementContext> received = new ArrayList<>();
        new ManagementSections(List.of(new FakeSection("x", 1, "t", "secao", c -> true, c -> {
            received.add(c);
            return Map.of();
        }))).render(CONTEXT);
        assertThat(received).containsExactly(CONTEXT);
    }

    @Test
    void keyDuplicadaImpedeASubidaDoContexto() {
        new ApplicationContextRunner()
                .withBean(ManagementSections.class)
                .withBean("secaoUm", ManagementSection.class, () -> section("painel", 100))
                .withBean("secaoDois", ManagementSection.class, () -> section("painel", 150))
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause().hasMessageContaining("duplicada"));
    }

    @Test
    void contextoSobeSemNenhumaSecaoEComSecoesValidas() {
        new ApplicationContextRunner()
                .withBean(ManagementSections.class)
                .run(context -> assertThat(context).hasNotFailed().getBean(ManagementSections.class)
                        .satisfies(s -> assertThat(s.keys()).isEmpty()));
        new ApplicationContextRunner()
                .withBean(ManagementSections.class)
                .withBean("secaoUm", ManagementSection.class, () -> section("painel", 100))
                .withBean("secaoDois", ManagementSection.class, () -> section("checkin", 200))
                .run(context -> assertThat(context.getBean(ManagementSections.class).keys())
                        .containsExactly("painel", "checkin"));
    }

    private static ManagementSection section(String key, int order) {
        return new FakeSection(key, order, "teste/" + key, "secao", c -> true, c -> Map.of());
    }

    private record FakeSection(String key, int order, String template, String fragment,
                               Predicate<ManagementContext> applies,
                               java.util.function.Function<ManagementContext, Map<String, Object>> data)
            implements ManagementSection {

        @Override
        public boolean appliesTo(ManagementContext context) {
            return applies.test(context);
        }

        @Override
        public Map<String, Object> model(ManagementContext context) {
            return data.apply(context);
        }
    }
}
