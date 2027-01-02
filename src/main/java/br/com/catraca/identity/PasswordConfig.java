package br.com.catraca.identity;

import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration(proxyBeanMethods = false)
public class PasswordConfig {

    /** Limite do BCrypt: só os primeiros 72 bytes contam. */
    public static final int BCRYPT_MAX_BYTES = 72;

    /**
     * BCrypt com custo padrão (10). Senha com mais de 72 bytes nunca confere: no login é uma
     * falha comum (/entrar?erro), nunca 500. O cadastro recusa essas senhas antes de codificar.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder() {
            @Override
            protected boolean matchesNonNull(String rawPassword, String encodedPassword) {
                if (rawPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
                    return false;
                }
                return super.matchesNonNull(rawPassword, encodedPassword);
            }
        };
    }
}
