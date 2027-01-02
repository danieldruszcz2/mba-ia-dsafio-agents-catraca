package br.com.catraca.events;

/** Violação de um campo do formulário de evento. field ∈ name, startsAt, venue, capacity, price. */
public record FieldViolation(String field, String message) {
}
