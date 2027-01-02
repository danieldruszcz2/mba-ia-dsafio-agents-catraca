package br.com.catraca.sales;

import br.com.catraca.domain.TicketStatus;
import java.util.Objects;

/** Rótulo exato de cada status na interface (PRD, seção 3): pendente, confirmado, recusado, cancelado, estornado. */
public final class TicketStatusLabels {

    private TicketStatusLabels() {
    }

    public static String of(TicketStatus status) {
        return Objects.requireNonNull(status, "status").label();
    }
}
