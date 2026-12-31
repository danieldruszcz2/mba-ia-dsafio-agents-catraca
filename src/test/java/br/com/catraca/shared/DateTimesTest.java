package br.com.catraca.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class DateTimesTest {

    @Test
    void zonaDeSaoPaulo() {
        assertThat(DateTimes.ZONE).isEqualTo(ZoneId.of("America/Sao_Paulo"));
    }

    @Test
    void formataNoFusoDoProduto() {
        assertThat(DateTimes.format(Instant.parse("2030-12-06T00:00:00Z"))).isEqualTo("05/12/2030 21:00");
        assertThat(DateTimes.format(Instant.parse("2026-12-30T15:00:00Z"))).isEqualTo("30/12/2026 12:00");
    }

    @Test
    void offsetParaAApi() {
        assertThat(DateTimes.toOffsetDateTime(Instant.parse("2030-12-06T00:00:00Z")))
                .hasToString("2030-12-05T21:00-03:00");
    }

    @Test
    void viewFormattersRepassam() {
        ViewFormatters fmt = new ViewFormatters();
        assertThat(fmt.money(35000)).isEqualTo("R$ 350,00");
        assertThat(fmt.dateTime(Instant.parse("2030-12-06T00:00:00Z"))).isEqualTo("05/12/2030 21:00");
    }
}
