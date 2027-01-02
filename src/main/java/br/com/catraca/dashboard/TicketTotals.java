package br.com.catraca.dashboard;

/**
 * Projeção da consulta agregada do painel ({@link DashboardQueries#totals(String)}). Aliases de uma
 * palavra só, em minúsculas (o PostgreSQL dobra aliases sem aspas). Nenhum valor é nulo: a agregação
 * sem GROUP BY sempre devolve uma linha, com zeros quando o evento não tem ingressos.
 */
public interface TicketTotals {

    /** Ingressos CONFIRMED, com ou sem check-in. */
    Long getConfirmed();

    /** Ingressos PENDING. */
    Long getPending();

    /** Ingressos CONFIRMED com checked_in_at preenchido. */
    Long getCheckins();

    /** Soma de price_cents dos CONFIRMED (preço gravado em cada compra); 0 sem nenhum. */
    Long getRevenue();

    /** Ingressos REFUNDED, com ou sem check-in. */
    Long getRefunded();
}
