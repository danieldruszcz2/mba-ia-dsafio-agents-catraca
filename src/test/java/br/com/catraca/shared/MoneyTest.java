package br.com.catraca.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "0         | R$ 0,00",
            "1         | R$ 0,01",
            "99        | R$ 0,99",
            "100       | R$ 1,00",
            "35000     | R$ 350,00",
            "123456    | R$ 1.234,56",
            "100000    | R$ 1.000,00",
            "123456789 | R$ 1.234.567,89"
    })
    void formataComEspacoComumPontoDeMilharEVirgula(long cents, String expected) {
        assertThat(Money.format(cents)).isEqualTo(expected);
    }

    @Test
    void usaEspacoComumENuncaONaoSeparavel() {
        String text = Money.format(35000);
        assertThat(text).isEqualTo("R$ 350,00");
        assertThat(text.charAt(2)).isEqualTo(' ');
        assertThat(text).doesNotContain("\u00A0").doesNotContain("\u202F");
    }

    @Test
    void negativoLancaExcecao() {
        assertThatThrownBy(() -> Money.format(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 99, 100, 35000, 123456, 123456789, Long.MAX_VALUE})
    void parseInverteFormat(long cents) {
        assertThat(Money.parse(Money.format(cents))).isEqualTo(cents);
        assertThat(Money.parse(Money.format(cents).substring(3))).isEqualTo(cents);
    }

    @Test
    void parseAceitaComESemPrefixo() {
        assertThat(Money.parse("R$ 1.234,56")).isEqualTo(123456);
        assertThat(Money.parse("1.234,56")).isEqualTo(123456);
        assertThat(Money.parse("350,00")).isEqualTo(35000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "R$350,00", "R$\u00A0350,00", "350", "350,0", "350,000", "350.00", "1234,56",
            "1,234.56", "-1,00", "R$ -1,00", " 350,00", "350,00 ", "01,00", "1.23,45", "abc", "R$ "})
    void parseRecusaOutrosFormatos(String text) {
        assertThatThrownBy(() -> Money.parse(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parseRecusaNuloEEstouro() {
        assertThatThrownBy(() -> Money.parse(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.parse("999.999.999.999.999.999,99")).isInstanceOf(IllegalArgumentException.class);
    }
}
