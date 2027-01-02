package br.com.catraca.dashboard;

/**
 * Os seis indicadores de R12 de um evento, numa fotografia. Todos os valores são >= 0.
 *
 * @param confirmed      ingressos CONFIRMED, com ou sem check-in
 * @param pending        ingressos PENDING
 * @param checkins       ingressos CONFIRMED com checkedInAt != null
 * @param availableSeats SeatService.availableSeats(event) da F02 (R05; evento CANCELLED → 0)
 * @param revenueCents   soma de Ticket.priceCents dos ingressos CONFIRMED (preço gravado na compra)
 * @param refunded       ingressos REFUNDED
 */
public record DashboardSummary(
        int confirmed,
        int pending,
        int checkins,
        int availableSeats,
        long revenueCents,
        int refunded) {
}
