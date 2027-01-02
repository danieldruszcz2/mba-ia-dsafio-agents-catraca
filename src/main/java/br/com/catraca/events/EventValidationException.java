package br.com.catraca.events;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** Formulário de evento inválido (R01, R03, limites da decisão D4): no máximo uma violação por campo. */
public class EventValidationException extends RuntimeException {

    private final transient List<FieldViolation> violations;

    public EventValidationException(List<FieldViolation> violations) {
        super(describe(violations));
        this.violations = List.copyOf(violations);
    }

    /** Violações na ordem dos campos do formulário (name, startsAt, venue, capacity, price). */
    public List<FieldViolation> violations() {
        return violations;
    }

    private static String describe(List<FieldViolation> violations) {
        Objects.requireNonNull(violations, "violations");
        return violations.stream()
                .map(v -> v.field() + ": " + v.message())
                .collect(Collectors.joining("; ", "Evento inválido: ", ""));
    }
}
