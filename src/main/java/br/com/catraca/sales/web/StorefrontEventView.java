package br.com.catraca.sales.web;

import br.com.catraca.domain.Event;
import br.com.catraca.shared.DateTimes;
import br.com.catraca.shared.Money;

/**
 * Evento como a vitrine mostra: data em America/Sao_Paulo (dd/MM/yyyy HH:mm), preço em "R$ 100,00"
 * e vagas disponíveis (R05). Só campos simples: a view não toca em entidade.
 */
public record StorefrontEventView(String id, String name, String startsAt, String venue, String price,
                                  int availableSeats) {

    static StorefrontEventView of(Event event, int availableSeats) {
        return new StorefrontEventView(event.getId(), event.getName(), DateTimes.format(event.getStartsAt()),
                event.getVenue(), Money.format(event.getPriceCents()), availableSeats);
    }

    /** Sem vaga disponível: "Ingressos esgotados" no lugar da compra (R07, D1). */
    public boolean soldOut() {
        return availableSeats <= 0;
    }
}
