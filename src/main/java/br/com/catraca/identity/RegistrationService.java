package br.com.catraca.identity;

import br.com.catraca.domain.Role;
import br.com.catraca.domain.User;
import br.com.catraca.domain.UserRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Cadastro de participante: valida, checa e-mail já cadastrado e grava a conta com BCrypt. Sem login automático. */
@Service
public class RegistrationService {

    private static final String EMAIL_UNIQUE_CONSTRAINT = "users_email_key";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public RegistrationService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    public RegistrationResult register(RegistrationForm form) {
        Map<String, String> errors = form.validate();
        String email = form.normalizedEmail();
        if (!errors.containsKey("email") && users.existsByEmail(email)) {
            errors = withEmailTaken(errors);
        }
        if (!errors.isEmpty()) {
            return RegistrationResult.rejected(errors);
        }
        User user = User.create(form.normalizedName(), email, passwordEncoder.encode(form.getPassword()),
                Role.PARTICIPANT);
        try {
            return RegistrationResult.created(users.save(user).getId());
        } catch (DataIntegrityViolationException e) {
            // Cadastro simultâneo do mesmo e-mail: o índice único decide.
            String detail = String.valueOf(NestedExceptionUtils.getMostSpecificCause(e).getMessage());
            if (detail.contains(EMAIL_UNIQUE_CONSTRAINT)) {
                return RegistrationResult.rejected(withEmailTaken(Map.of()));
            }
            throw e;
        }
    }

    private static Map<String, String> withEmailTaken(Map<String, String> errors) {
        Map<String, String> ordered = new LinkedHashMap<>();
        if (errors.containsKey("name")) {
            ordered.put("name", errors.get("name"));
        }
        ordered.put("email", RegistrationForm.EMAIL_TAKEN);
        if (errors.containsKey("password")) {
            ordered.put("password", errors.get("password"));
        }
        return ordered;
    }
}
