package br.com.catraca.checkin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Normalização do código (decisão D2): strip + maiúsculas com Locale.ROOT; nada mais muda. */
class CheckinCodeTest {

    @ParameterizedTest(name = "[{0}] -> [{1}]")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "K7Q2M9XA       | K7Q2M9XA",
        "k7q2m9xa       | K7Q2M9XA",
        "\"  k7q2m9xa  \" | K7Q2M9XA",
        "\"K7Q2 M9XA\"    | \"K7Q2 M9XA\"",
        "k7q2-m9xa      | K7Q2-M9XA",
        "\" k7q2 m9xa \"  | \"K7Q2 M9XA\"",
        "INEXIST1       | INEXIST1",
    })
    void stripEMaiusculasPreservandoOMeio(String input, String expected) {
        assertThat(CheckinCode.normalize(input)).isEqualTo(expected);
    }

    @Test
    void tabulacaoEQuebraDeLinhaNasPontasSaem() {
        assertThat(CheckinCode.normalize("\tK7q2M9xA\r\n")).isEqualTo("K7Q2M9XA");
        assertThat(CheckinCode.normalize("K7Q2\tM9XA")).isEqualTo("K7Q2\tM9XA");
    }

    @Test
    void nuloVazioESoEspacosViramVazio() {
        assertThat(CheckinCode.normalize(null)).isEmpty();
        assertThat(CheckinCode.normalize("")).isEmpty();
        assertThat(CheckinCode.normalize("   ")).isEmpty();
        assertThat(CheckinCode.normalize(" \t\n ")).isEmpty();
    }

    @Test
    void maiusculasNaoDependemDoLocalePadrao() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat("i".toUpperCase()).as("pré-condição: locale turco ativo").isEqualTo("\u0130");
            assertThat(CheckinCode.normalize("abcdefgi")).isEqualTo("ABCDEFGI");
            assertThat(CheckinCode.normalize("  iiiiiiii ")).isEqualTo("IIIIIIII");
        } finally {
            Locale.setDefault(original);
        }
    }
}
