package br.com.catraca.sales;

import br.com.catraca.sales.PurchaseResult.InvalidRequest.Field;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Validação de entrada da compra (PRD 6.2, ordem 1; spec F03, seção 8): Bean Validation sobre o
 * próprio PurchaseCommand ({@code @NotBlank @Email} no e-mail, {@code @NotNull @Pattern("[0-9]{16}")}
 * no cartão), sem normalizar nada. Não toca no banco.
 */
@Component
public class PurchaseValidator {

    private final Validator validator;

    public PurchaseValidator(Validator validator) {
        this.validator = validator;
    }

    /** Campos inválidos do comando; vazio = entrada válida. */
    public Set<Field> invalidFields(PurchaseCommand command) {
        Objects.requireNonNull(command, "command");
        Set<Field> fields = EnumSet.noneOf(Field.class);
        for (ConstraintViolation<PurchaseCommand> violation : validator.validate(command)) {
            fields.add(field(violation.getPropertyPath().toString()));
        }
        return Collections.unmodifiableSet(fields);
    }

    private static Field field(String property) {
        return switch (property) {
            case "buyerEmail" -> Field.BUYER_EMAIL;
            case "cardNumber" -> Field.CARD_NUMBER;
            default -> throw new IllegalStateException("Violação em campo inesperado: " + property);
        };
    }
}
