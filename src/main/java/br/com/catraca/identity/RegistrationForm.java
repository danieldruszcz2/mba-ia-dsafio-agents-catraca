package br.com.catraca.identity;

import br.com.catraca.shared.Emails;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Formulário de cadastro de participante, validado em código (sem Bean Validation): no máximo uma
 * mensagem por campo, a da primeira regra que falhar, na ordem name, email, password.
 * A duplicidade de e-mail é checada pelo RegistrationService.
 */
public class RegistrationForm {

    public static final int NAME_MAX_LENGTH = 100;
    public static final int PASSWORD_MIN_LENGTH = 6;
    public static final int PASSWORD_MAX_LENGTH = 72;
    public static final int PASSWORD_MAX_BYTES = 72;

    public static final String NAME_REQUIRED = "Informe o nome";
    public static final String NAME_TOO_LONG = "O nome deve ter até 100 caracteres";
    public static final String EMAIL_REQUIRED = "Informe o e-mail";
    public static final String EMAIL_INVALID = "E-mail inválido";
    public static final String EMAIL_TAKEN = "E-mail já cadastrado";
    public static final String PASSWORD_LENGTH = "A senha deve ter entre 6 e 72 caracteres";

    private String name;
    private String email;
    private String password;

    public RegistrationForm() {
    }

    public RegistrationForm(String name, String email, String password) {
        this.name = name;
        this.email = email;
        this.password = password;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    /** Nome com trim (null → ""). */
    public String normalizedName() {
        return name == null ? "" : name.trim();
    }

    /** E-mail com Emails.normalize (trim + minúsculas; null → ""). */
    public String normalizedEmail() {
        return Emails.normalize(email);
    }

    /**
     * Erros de formato por campo ("name", "email", "password"), na ordem dos campos.
     * Vazio quando o formulário é válido (sem contar a duplicidade do e-mail).
     */
    public Map<String, String> validate() {
        Map<String, String> errors = new LinkedHashMap<>();
        String trimmedName = normalizedName();
        if (trimmedName.isEmpty()) {
            errors.put("name", NAME_REQUIRED);
        } else if (trimmedName.codePointCount(0, trimmedName.length()) > NAME_MAX_LENGTH) {
            errors.put("name", NAME_TOO_LONG);
        }

        String normalizedEmail = normalizedEmail();
        if (normalizedEmail.isEmpty()) {
            errors.put("email", EMAIL_REQUIRED);
        } else if (!Emails.isValid(normalizedEmail)) {
            errors.put("email", EMAIL_INVALID);
        }

        String raw = password == null ? "" : password;
        int characters = raw.codePointCount(0, raw.length());
        if (characters < PASSWORD_MIN_LENGTH || characters > PASSWORD_MAX_LENGTH
                || raw.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
            errors.put("password", PASSWORD_LENGTH);
        }
        return errors;
    }
}
