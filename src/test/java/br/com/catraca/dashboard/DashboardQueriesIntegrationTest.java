package br.com.catraca.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Consulta agregada do painel (spec F06, seção 3) contra o PostgreSQL real: cada total segue a
 * definição de R12, com ingressos em todos os status, preços diferentes e dos dois canais.
 */
class DashboardQueriesIntegrationTest extends IntegrationTestBase {

    @Autowired
    DashboardQueries queries;

    private Long organizerId;
    private Long participantId;

    @BeforeEach
    void setUp() {
        organizerId = testUsers.organizerA().id();
        participantId = testUsers.participant().id();
    }

    @Test
    void cadaTotalSegueADefinicaoComTodosOsStatusEOsDoisCanais() {
        Event event = fixtures.publishedEvent(organizerId, 20, 10000);
        String id = event.getId();
        ticket(id, TicketStatus.PENDING, TicketChannel.STOREFRONT, 1_000, false);
        ticket(id, TicketStatus.PENDING, TicketChannel.PARTNER_API, 2_000, false);
        ticket(id, TicketStatus.CONFIRMED, TicketChannel.STOREFRONT, 3_000, false);
        ticket(id, TicketStatus.CONFIRMED, TicketChannel.PARTNER_API, 4_500, false);
        ticket(id, TicketStatus.CONFIRMED, TicketChannel.STOREFRONT, 7_000, true);
        ticket(id, TicketStatus.CONFIRMED, TicketChannel.PARTNER_API, 11_000, true);
        ticket(id, TicketStatus.DECLINED, TicketChannel.STOREFRONT, 13_000, false);
        ticket(id, TicketStatus.DECLINED, TicketChannel.PARTNER_API, 17_000, false);
        ticket(id, TicketStatus.CANCELLED, TicketChannel.STOREFRONT, 19_000, false);
        ticket(id, TicketStatus.CANCELLED, TicketChannel.PARTNER_API, 23_000, false);
        ticket(id, TicketStatus.REFUNDED, TicketChannel.STOREFRONT, 29_000, false);
        ticket(id, TicketStatus.REFUNDED, TicketChannel.PARTNER_API, 31_000, true);
        ticket(id, TicketStatus.REFUNDED, TicketChannel.STOREFRONT, 37_000, true);

        TicketTotals totals = queries.totals(id);

        assertThat(totals.getConfirmed()).as("confirmados, com e sem check-in").isEqualTo(4L);
        assertThat(totals.getPending()).as("pendentes").isEqualTo(2L);
        assertThat(totals.getCheckins()).as("só confirmados com check-in (estornado com check-in fora)")
                .isEqualTo(2L);
        assertThat(totals.getRevenue()).as("preço gravado dos confirmados; nada de pendente, recusado, "
                + "cancelado ou estornado").isEqualTo(3_000L + 4_500L + 7_000L + 11_000L);
        assertThat(totals.getRefunded()).as("estornados, com e sem check-in").isEqualTo(3L);
    }

    @ParameterizedTest
    @EnumSource(TicketStatus.class)
    void umIngressoDeCadaStatus(TicketStatus status) {
        Event event = fixtures.publishedEvent(organizerId, 5, 10000);
        ticket(event.getId(), status, TicketChannel.PARTNER_API, 4_321, false);

        TicketTotals totals = queries.totals(event.getId());

        boolean confirmed = status == TicketStatus.CONFIRMED;
        assertThat(totals.getConfirmed()).as(status.name()).isEqualTo(confirmed ? 1L : 0L);
        assertThat(totals.getPending()).as(status.name()).isEqualTo(status == TicketStatus.PENDING ? 1L : 0L);
        assertThat(totals.getCheckins()).as(status.name()).isZero();
        assertThat(totals.getRevenue()).as(status.name()).isEqualTo(confirmed ? 4_321L : 0L);
        assertThat(totals.getRefunded()).as(status.name()).isEqualTo(status == TicketStatus.REFUNDED ? 1L : 0L);
    }

    @Test
    void checkinContaSoNoConfirmado() {
        Event event = fixtures.publishedEvent(organizerId, 5, 10000);
        ticket(event.getId(), TicketStatus.CONFIRMED, TicketChannel.STOREFRONT, 5_000, true);

        TicketTotals confirmed = queries.totals(event.getId());
        assertThat(confirmed.getConfirmed()).isEqualTo(1L);
        assertThat(confirmed.getCheckins()).isEqualTo(1L);
        assertThat(confirmed.getRevenue()).isEqualTo(5_000L);

        Event other = fixtures.publishedEvent(organizerId, 5, 10000);
        ticket(other.getId(), TicketStatus.REFUNDED, TicketChannel.STOREFRONT, 5_000, true);

        TicketTotals refunded = queries.totals(other.getId());
        assertThat(refunded.getConfirmed()).isZero();
        assertThat(refunded.getCheckins()).as("estornado com check-in não é mais confirmado").isZero();
        assertThat(refunded.getRevenue()).isZero();
        assertThat(refunded.getRefunded()).isEqualTo(1L);
    }

    @Test
    void eventoSemIngressosDevolveUmaLinhaComZeros() {
        Event event = fixtures.draftEvent(organizerId, 7, 10000);

        assertZeros(queries.totals(event.getId()));
        assertZeros(queries.totals("evt_naoexis0"));
    }

    @Test
    void ingressosDeOutroEventoNaoEntram() {
        Event event = fixtures.publishedEvent(organizerId, 10, 10000);
        Event other = fixtures.publishedEvent(testUsers.organizerB().id(), 10, 10000);
        for (TicketStatus status : TicketStatus.values()) {
            ticket(other.getId(), status, TicketChannel.PARTNER_API, 9_900, false);
            ticket(other.getId(), status, TicketChannel.STOREFRONT, 9_900, false);
        }
        ticket(other.getId(), TicketStatus.CONFIRMED, TicketChannel.PARTNER_API, 9_900, true);
        ticket(event.getId(), TicketStatus.CONFIRMED, TicketChannel.STOREFRONT, 1_500, false);

        TicketTotals totals = queries.totals(event.getId());
        assertThat(totals.getConfirmed()).isEqualTo(1L);
        assertThat(totals.getPending()).isZero();
        assertThat(totals.getCheckins()).isZero();
        assertThat(totals.getRevenue()).isEqualTo(1_500L);
        assertThat(totals.getRefunded()).isZero();

        TicketTotals others = queries.totals(other.getId());
        assertThat(others.getConfirmed()).isEqualTo(3L);
        assertThat(others.getPending()).isEqualTo(2L);
        assertThat(others.getCheckins()).isEqualTo(1L);
        assertThat(others.getRevenue()).isEqualTo(3 * 9_900L);
        assertThat(others.getRefunded()).isEqualTo(2L);
    }

    private void ticket(String eventId, TicketStatus status, TicketChannel channel, long priceCents,
                        boolean checkedIn) {
        Long participant = channel == TicketChannel.STOREFRONT ? participantId : null;
        fixtures.ticket(eventId, status, channel, participant, priceCents, checkedIn);
    }

    private static void assertZeros(TicketTotals totals) {
        assertThat(totals).isNotNull();
        assertThat(totals.getConfirmed()).isZero();
        assertThat(totals.getPending()).isZero();
        assertThat(totals.getCheckins()).isZero();
        assertThat(totals.getRevenue()).isZero();
        assertThat(totals.getRefunded()).isZero();
    }
}
