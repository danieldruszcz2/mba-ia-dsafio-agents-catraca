package br.com.catraca.shared;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Email;
import java.util.Locale;
import java.util.regex.Pattern;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

/** Normalização e validação de e-mail, comuns ao cadastro (F01) e às compras (F03, F04). */
public final class Emails {

    public static final int MAX_LENGTH = 254;

    private static final Pattern FORMAT = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Validator VALIDATOR;

    static {
        ValidatorFactory factory = Validation.byDefaultProvider()
                .configure()
                .messageInterpolator(new ParameterMessageInterpolator())
                .buildValidatorFactory();
        VALIDATOR = factory.getValidator();
    }

    private Emails() {
    }

    /** trim + toLowerCase(Locale.ROOT); null → "". */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Para e-mail já normalizado: até 254 caracteres, formato algo@dominio.tld
     * e aceito pelo {@code @Email} do Bean Validation.
     */
    public static boolean isValid(String email) {
        if (email == null || email.isEmpty() || email.length() > MAX_LENGTH) {
            return false;
        }
        if (!FORMAT.matcher(email).matches()) {
            return false;
        }
        return VALIDATOR.validateValue(EmailHolder.class, "email", email).isEmpty();
    }

    private static final class EmailHolder {
        @Email
        private String email;
    }
}
