package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Preço em reais ↔ centavos (spec F02, seção 8, decisão D4). */
class PriceInputTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "100|10000",
            "100,00|10000",
            "100.00|10000",
            "99,9|9990",
            "99.9|9990",
            "0,01|1",
            "'  120,50  '|12050",
            "1|100",
            "1000000|100000000",
            "1000000,00|100000000",
            "1000000.00|100000000",
            "00100|10000"
    })
    void formatosAceitos(String text, long cents) {
        PriceInput.Parsed parsed = PriceInput.parse(text);
        assertThat(parsed.valid()).as(text).isTrue();
        assertThat(parsed.cents()).as(text).isEqualTo(cents);
        assertThat(parsed.error()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0,00", "0.00", "-10", "-10,50", "-0"})
    void zeroOuNegativoNaoEMaiorQueZero(String text) {
        assertThat(PriceInput.parse(text).error()).as(text).isEqualTo("O preço deve ser maior que zero.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "1.000,00", "1,000.00", "10,001", "10.001", "R$ 100,00", "100,", ",50", "1e3",
            "+100", "10 0", "", "   "})
    void formatoInvalido(String text) {
        assertThat(PriceInput.parse(text).error()).as(text)
                .isEqualTo("Informe o preço em reais, como 100, 100,00 ou 100.00.");
    }

    @Test
    void nuloEFormatoInvalido() {
        assertThat(PriceInput.parse(null).error()).isEqualTo("Informe o preço em reais, como 100, 100,00 ou 100.00.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1000000,01", "1000000.01", "1000001", "99999999999999999999999999"})
    void acimaDoLimite(String text) {
        assertThat(PriceInput.parse(text).error()).as(text).isEqualTo("O preço deve ser no máximo R$ 1.000.000,00.");
    }

    @Test
    void checagemDeCentavosTipados() {
        assertThat(PriceInput.check(1)).isNull();
        assertThat(PriceInput.check(100_000_000)).isNull();
        assertThat(PriceInput.check(0)).isEqualTo("O preço deve ser maior que zero.");
        assertThat(PriceInput.check(-5)).isEqualTo("O preço deve ser maior que zero.");
        assertThat(PriceInput.check(100_000_001)).isEqualTo("O preço deve ser no máximo R$ 1.000.000,00.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "10000|100,00",
            "1234567|12345,67",
            "9990|99,90",
            "1|0,01",
            "12050|120,50",
            "100000000|1000000,00"
    })
    void formatacaoParaEdicaoSemSeparadorDeMilhar(long cents, String text) {
        assertThat(PriceInput.format(cents)).isEqualTo(text);
        assertThat(PriceInput.parse(text).cents()).as("reenvio sem mudança").isEqualTo(cents);
    }

    @Test
    void formatacaoDeNegativoFalha() {
        assertThatThrownBy(() -> PriceInput.format(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
