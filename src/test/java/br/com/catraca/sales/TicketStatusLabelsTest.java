package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.TicketStatus;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Rótulos exatos do PRD, seção 3. */
class TicketStatusLabelsTest {

    @Test
    void rotulosExatos() {
        Map<TicketStatus, String> labels = new EnumMap<>(TicketStatus.class);
        for (TicketStatus status : TicketStatus.values()) {
            labels.put(status, TicketStatusLabels.of(status));
        }
        assertThat(labels).containsExactly(
                Map.entry(TicketStatus.PENDING, "pendente"),
                Map.entry(TicketStatus.CONFIRMED, "confirmado"),
                Map.entry(TicketStatus.DECLINED, "recusado"),
                Map.entry(TicketStatus.CANCELLED, "cancelado"),
                Map.entry(TicketStatus.REFUNDED, "estornado"));
    }

    @Test
    void statusNuloLancaNpe() {
        assertThatThrownBy(() -> TicketStatusLabels.of(null)).isInstanceOf(NullPointerException.class);
    }
}
