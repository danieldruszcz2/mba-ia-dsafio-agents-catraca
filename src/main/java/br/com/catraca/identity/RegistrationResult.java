package br.com.catraca.identity;

import java.util.Map;

/** Resultado do cadastro: id da conta criada ou os erros por campo (na ordem dos campos). */
public record RegistrationResult(Long userId, Map<String, String> errors) {

    public RegistrationResult {
        errors = Map.copyOf(errors);
    }

    public static RegistrationResult created(Long userId) {
        return new RegistrationResult(userId, Map.of());
    }

    public static RegistrationResult rejected(Map<String, String> errors) {
        return new RegistrationResult(null, errors);
    }

    public boolean success() {
        return userId != null;
    }
}
