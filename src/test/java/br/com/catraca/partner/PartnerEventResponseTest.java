package br.com.catraca.partner;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** startsAt da API (D5): America/Sao_Paulo, segundos sempre presentes, sem frações, offset numérico. */
class PartnerEventResponseTest {

    @Test
    void converteParaOFusoDoProduto() {
        assertThat(PartnerEventResponse.formatStartsAt(Instant.parse("2027-01-16T00:00:00Z")))
                .isEqualTo("2027-01-15T21:00:00-03:00");
    }

    @Test
    void mantemSegundosESemFracoes() {
        assertThat(PartnerEventResponse.formatStartsAt(Instant.parse("2027-01-16T00:00:07.123456789Z")))
                .isEqualTo("2027-01-15T21:00:07-03:00");
        assertThat(PartnerEventResponse.formatStartsAt(Instant.parse("2027-01-16T00:00:59.999Z")))
                .isEqualTo("2027-01-15T21:00:59-03:00");
    }

    @ParameterizedTest
    @CsvSource({
            "2031-03-10T21:00, 2031-03-10T21:00:00-03:00",
            "2027-07-01T00:00, 2027-07-01T00:00:00-03:00",
            "2030-12-31T23:59, 2030-12-31T23:59:00-03:00",
            "2027-02-15T03:00, 2027-02-15T03:00:00-03:00"})
    void offsetSempreNumerico(String local, String expected) {
        Instant instant = LocalDateTime.parse(local).atZone(br.com.catraca.events.EventService.ZONE).toInstant();
        String formatted = PartnerEventResponse.formatStartsAt(instant);
        assertThat(formatted).isEqualTo(expected).doesNotEndWith("Z")
                .matches("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}[+-][0-9]{2}:[0-9]{2}$");
    }

    @Test
    void ofUsaOsCamposDoEventoEAsVagasRecebidas() {
        Event event = Event.draft(1L, "Jazz no Porão", Instant.parse("2027-01-16T00:00:00Z"), "Porão", 50, 12345);

        PartnerEventResponse response = PartnerEventResponse.of(event, 7);

        assertThat(response.id()).isEqualTo(event.getId()).matches("^evt_[a-z0-9]{8}$");
        assertThat(response.name()).isEqualTo("Jazz no Porão");
        assertThat(response.startsAt()).isEqualTo("2027-01-15T21:00:00-03:00");
        assertThat(response.priceCents()).isEqualTo(12345L);
        assertThat(response.availableSeats()).isEqualTo(7);
    }

    @Test
    void exatamenteOsCamposDoContrato() {
        assertThat(Arrays.stream(PartnerEventResponse.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("id", "name", "startsAt", "priceCents", "availableSeats");
    }
}
