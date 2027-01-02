package br.com.catraca.events;

import java.time.Instant;

/**
 * Dados de um evento já tipados: entrada do EventService para quem não vem do formulário
 * (fixtures de teste das outras features). As mesmas regras do formulário valem aqui.
 */
public record EventData(String name, Instant startsAt, String venue, int capacity, long priceCents) {
}
