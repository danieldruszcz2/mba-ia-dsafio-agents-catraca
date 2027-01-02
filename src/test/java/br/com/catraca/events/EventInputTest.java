package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.testsupport.AdjustableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Conversão e mensagens do formulário de evento (spec F02, seção 8; R01; decisão D4). */
class EventInputTest {

    private static final String FUTURO = "2030-12-05T21:00";

    private final AdjustableClock clock = new AdjustableClock();

    @BeforeEach
    void setUp() {
        clock.reset(); // 2026-12-30T12:00:00-03:00
    }

    // ---------------------------------------------------------------- formulário válido

    @Test
    void formularioValidoViraDadosNormalizados() {
        EventData data = valid(new EventForm("  Jazz no Porão  ", " " + FUTURO + " ", "  Porão  ", " 5 ", " 100,00 "));
        assertThat(data).isEqualTo(new EventData("Jazz no Porão", Instant.parse("2030-12-06T00:00:00Z"), "Porão", 5,
                10000));
    }

    @Test
    void dataInterpretadaEmSaoPaulo() {
        assertThat(valid(form(FUTURO, "5", "100")).startsAt()).isEqualTo(Instant.parse("2030-12-06T00:00:00Z"));
        assertThat(valid(form("2031-01-15T19:00", "5", "100")).startsAt())
                .isEqualTo(Instant.parse("2031-01-15T22:00:00Z"));
    }

    @Test
    void segundosOpcionais() {
        assertThat(valid(form("2030-12-05T21:00:30", "5", "100")).startsAt())
                .isEqualTo(Instant.parse("2030-12-06T00:00:30Z"));
        assertThat(valid(form("2030-12-05T21:00:00", "5", "100")).startsAt())
                .isEqualTo(Instant.parse("2030-12-06T00:00:00Z"));
    }

    @Test
    void precoNosTresFormatos() {
        for (String price : List.of("100", "100,00", "100.00")) {
            assertThat(valid(form(FUTURO, "5", price)).priceCents()).as(price).isEqualTo(10000);
        }
        assertThat(valid(form(FUTURO, "5", "99,9")).priceCents()).isEqualTo(9990);
    }

    // ---------------------------------------------------------------- nome e local

    @Test
    void nomeVazio() {
        for (String name : new String[] {null, "", "   "}) {
            assertThat(errors(new EventForm(name, FUTURO, "Porão", "5", "100")))
                    .containsExactly(new FieldViolation("name", "Informe o nome do evento."));
        }
    }

    @Test
    void nomeCom120E121Caracteres() {
        assertThat(valid(new EventForm("n".repeat(120), FUTURO, "Porão", "5", "100")).name()).hasSize(120);
        assertThat(valid(new EventForm(" " + "ç".repeat(120) + " ", FUTURO, "Porão", "5", "100")).name())
                .hasSize(120);
        assertThat(errors(new EventForm("n".repeat(121), FUTURO, "Porão", "5", "100")))
                .containsExactly(new FieldViolation("name", "O nome deve ter no máximo 120 caracteres."));
    }

    @Test
    void localVazio() {
        for (String venue : new String[] {null, "", "  "}) {
            assertThat(errors(new EventForm("Show", FUTURO, venue, "5", "100")))
                    .containsExactly(new FieldViolation("venue", "Informe o local do evento."));
        }
    }

    @Test
    void localCom120E121Caracteres() {
        assertThat(valid(new EventForm("Show", FUTURO, "l".repeat(120), "5", "100")).venue()).hasSize(120);
        assertThat(errors(new EventForm("Show", FUTURO, "l".repeat(121), "5", "100")))
                .containsExactly(new FieldViolation("venue", "O local deve ter no máximo 120 caracteres."));
    }

    // ---------------------------------------------------------------- data de início

    @Test
    void dataVazia() {
        for (String startsAt : new String[] {null, "", "  "}) {
            assertThat(errors(form(startsAt, "5", "100")))
                    .containsExactly(new FieldViolation("startsAt", "Informe a data e hora de início."));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"05/12/2030 21:00", "2030-12-05", "2030-12-05 21:00", "2030-13-01T10:00",
            "2030-02-30T10:00", "2030-12-05T25:00", "2030-12-05T21:00:00.000", "2030-12-05T21:00-03:00",
            "2030-12-05T21:00Z", "amanhã", "2030-12-5T21:00"})
    void dataEmFormatoInvalido(String startsAt) {
        assertThat(errors(form(startsAt, "5", "100"))).as(startsAt)
                .containsExactly(new FieldViolation("startsAt", "Data e hora de início inválidas."));
    }

    @Test
    void fronteiraDeR01AgoraRejeitaEUmMinutoDepoisAceita() {
        assertThat(errors(form("2026-12-30T12:00", "5", "100")))
                .containsExactly(new FieldViolation("startsAt", "A data de início precisa estar no futuro."));
        assertThat(errors(form("2026-12-30T11:59", "5", "100")))
                .containsExactly(new FieldViolation("startsAt", "A data de início precisa estar no futuro."));
        assertThat(errors(form("2020-01-10T20:00", "5", "100")))
                .containsExactly(new FieldViolation("startsAt", "A data de início precisa estar no futuro."));
        assertThat(valid(form("2026-12-30T12:01", "5", "100")).startsAt())
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(1)));
        assertThat(valid(form("2026-12-30T12:00:01", "5", "100")).startsAt())
                .isEqualTo(clock.instant().plusSeconds(1));
    }

    @Test
    void fronteiraDeR01SegueORelogio() {
        clock.advance(Duration.ofDays(1));
        assertThat(errors(form("2026-12-31T12:00", "5", "100")))
                .containsExactly(new FieldViolation("startsAt", "A data de início precisa estar no futuro."));
        assertThat(valid(form("2026-12-31T12:01", "5", "100"))).isNotNull();
    }

    // ---------------------------------------------------------------- lotação

    @ParameterizedTest
    @ValueSource(strings = {"2.5", "2,5", "0", "-1", "abc", "", "  ", "1e3", "+5", "5 5", "-99999999999999999999"})
    void lotacaoNaoInteiraOuMenorQueUm(String capacity) {
        assertThat(errors(form(FUTURO, capacity, "100"))).as(capacity)
                .containsExactly(new FieldViolation("capacity",
                        "A lotação deve ser um número inteiro maior ou igual a 1."));
    }

    @Test
    void lotacaoNula() {
        assertThat(errors(form(FUTURO, null, "100"))).containsExactly(new FieldViolation("capacity",
                "A lotação deve ser um número inteiro maior ou igual a 1."));
    }

    @Test
    void lotacaoNosLimites() {
        assertThat(valid(form(FUTURO, "1", "100")).capacity()).isEqualTo(1);
        assertThat(valid(form(FUTURO, "1000000", "100")).capacity()).isEqualTo(1_000_000);
        assertThat(valid(form(FUTURO, " 007 ", "100")).capacity()).isEqualTo(7);
        for (String capacity : List.of("1000001", "99999999999999999999999")) {
            assertThat(errors(form(FUTURO, capacity, "100"))).as(capacity)
                    .containsExactly(new FieldViolation("capacity", "A lotação deve ser no máximo 1.000.000."));
        }
    }

    @Test
    void lotacaoMenorQueAsOcupadas() {
        EventInput.Validated result = EventInput.validate(form(FUTURO, "2", "100"), clock.instant())
                .rejectCapacityBelow(3);
        assertThat(result.violations()).containsExactly(new FieldViolation("capacity",
                "A lotação não pode ficar menor que as vagas ocupadas (3)."));
        assertThat(EventInput.validate(form(FUTURO, "3", "100"), clock.instant()).rejectCapacityBelow(3).hasErrors())
                .isFalse();
        assertThat(EventInput.validate(form(FUTURO, "8", "100"), clock.instant()).rejectCapacityBelow(3).hasErrors())
                .isFalse();
    }

    @Test
    void lotacaoInvalidaMantemSoAMensagemDeFormatoMesmoComOcupadas() {
        EventInput.Validated result = EventInput.validate(form(FUTURO, "abc", "100"), clock.instant())
                .rejectCapacityBelow(3);
        assertThat(result.violations()).containsExactly(new FieldViolation("capacity",
                "A lotação deve ser um número inteiro maior ou igual a 1."));
    }

    // ---------------------------------------------------------------- preço

    @Test
    void mensagensDePreco() {
        assertThat(errors(form(FUTURO, "5", "0"))).containsExactly(
                new FieldViolation("price", "O preço deve ser maior que zero."));
        assertThat(errors(form(FUTURO, "5", "-10"))).containsExactly(
                new FieldViolation("price", "O preço deve ser maior que zero."));
        assertThat(errors(form(FUTURO, "5", "1.000,00"))).containsExactly(
                new FieldViolation("price", "Informe o preço em reais, como 100, 100,00 ou 100.00."));
        assertThat(errors(form(FUTURO, "5", ""))).containsExactly(
                new FieldViolation("price", "Informe o preço em reais, como 100, 100,00 ou 100.00."));
        assertThat(errors(form(FUTURO, "5", "1000000,01"))).containsExactly(
                new FieldViolation("price", "O preço deve ser no máximo R$ 1.000.000,00."));
        assertThat(valid(form(FUTURO, "5", "1000000,00")).priceCents()).isEqualTo(100_000_000L);
    }

    // ---------------------------------------------------------------- várias violações

    @Test
    void todasAsViolacoesDeUmaVezUmaPorCampoNaOrdemDoFormulario() {
        EventInput.Validated result = EventInput.validate(
                new EventForm("", "2020-01-10T20:00", "l".repeat(121), "0", "abc"), clock.instant());
        assertThat(result.violations()).containsExactly(
                new FieldViolation("name", "Informe o nome do evento."),
                new FieldViolation("startsAt", "A data de início precisa estar no futuro."),
                new FieldViolation("venue", "O local deve ter no máximo 120 caracteres."),
                new FieldViolation("capacity", "A lotação deve ser um número inteiro maior ou igual a 1."),
                new FieldViolation("price", "Informe o preço em reais, como 100, 100,00 ou 100.00."));
        assertThatThrownBy(result::data).isInstanceOf(EventValidationException.class)
                .satisfies(e -> assertThat(((EventValidationException) e).violations()).hasSize(5));
    }

    @Test
    void formularioTodoVazio() {
        assertThat(errors(new EventForm())).extracting(FieldViolation::field)
                .containsExactly("name", "startsAt", "venue", "capacity", "price");
    }

    // ---------------------------------------------------------------- entrada tipada (EventData)

    @Test
    void dadosTipadosValidos() {
        EventData data = new EventData("  Show ", clock.instant().plus(Duration.ofDays(1)), " Bar ", 10, 5000);
        EventData normalized = EventInput.validate(data, clock.instant()).data();
        assertThat(normalized).isEqualTo(new EventData("Show", data.startsAt(), "Bar", 10, 5000));
    }

    @Test
    void dadosTipadosComAsMesmasMensagens() {
        EventInput.Validated result = EventInput.validate(new EventData(null, clock.instant(), "", 0, 0),
                clock.instant());
        assertThat(result.violations()).containsExactly(
                new FieldViolation("name", "Informe o nome do evento."),
                new FieldViolation("startsAt", "A data de início precisa estar no futuro."),
                new FieldViolation("venue", "Informe o local do evento."),
                new FieldViolation("capacity", "A lotação deve ser um número inteiro maior ou igual a 1."),
                new FieldViolation("price", "O preço deve ser maior que zero."));

        assertThat(EventInput.validate(new EventData("n".repeat(121), null, "l".repeat(121), 1_000_001,
                100_000_001), clock.instant()).violations()).containsExactly(
                new FieldViolation("name", "O nome deve ter no máximo 120 caracteres."),
                new FieldViolation("startsAt", "Informe a data e hora de início."),
                new FieldViolation("venue", "O local deve ter no máximo 120 caracteres."),
                new FieldViolation("capacity", "A lotação deve ser no máximo 1.000.000."),
                new FieldViolation("price", "O preço deve ser no máximo R$ 1.000.000,00."));
    }

    // ---------------------------------------------------------------- pré-preenchimento

    @Test
    void formatacaoDaDataParaOFormulario() {
        assertThat(EventInput.formatStartsAt(Instant.parse("2030-12-06T00:00:00Z"))).isEqualTo(FUTURO);
        assertThat(EventInput.formatStartsAt(Instant.parse("2020-01-10T23:00:00Z"))).isEqualTo("2020-01-10T20:00");
        assertThat(EventInput.formatStartsAt(Instant.parse("2030-12-06T00:00:30Z"))).isEqualTo("2030-12-05T21:00:30");
    }

    @Test
    void formularioDeEdicaoPrePreenchidoPodeSerReenviadoSemMudanca() {
        Event event = Event.draft(1L, "Jazz no Porão", Instant.parse("2030-12-06T00:00:00Z"), "Porão", 5, 1234567);
        EventForm form = EventForm.of(event);
        assertThat(form.getName()).isEqualTo("Jazz no Porão");
        assertThat(form.getStartsAt()).isEqualTo(FUTURO);
        assertThat(form.getVenue()).isEqualTo("Porão");
        assertThat(form.getCapacity()).isEqualTo("5");
        assertThat(form.getPrice()).isEqualTo("12345,67");
        assertThat(valid(form)).isEqualTo(new EventData("Jazz no Porão", event.getStartsAt(), "Porão", 5, 1234567));
        assertThat(EventForm.of(Event.draft(1L, "S", event.getStartsAt(), "B", 1, 10000)).getPrice())
                .isEqualTo("100,00");
    }

    // ---------------------------------------------------------------- apoio

    private static EventForm form(String startsAt, String capacity, String price) {
        return new EventForm("Show", startsAt, "Porão", capacity, price);
    }

    private EventData valid(EventForm form) {
        EventInput.Validated result = EventInput.validate(form, clock.instant());
        assertThat(result.violations()).as(form.toString()).isEmpty();
        return result.data();
    }

    private List<FieldViolation> errors(EventForm form) {
        return EventInput.validate(form, clock.instant()).violations();
    }
}
