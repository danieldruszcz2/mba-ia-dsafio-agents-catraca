package br.com.catraca.checkin;

import java.util.Locale;

/**
 * Normalização do código digitado no check-in (decisão D2 da spec): espaços nas pontas removidos e
 * letras em maiúsculas ({@link Locale#ROOT}, sem o "i" turco). Espaços internos, hífens e outros
 * caracteres ficam como estão. {@code null} vira "" (sem código).
 */
public final class CheckinCode {

    private CheckinCode() {
    }

    public static String normalize(String code) {
        if (code == null) {
            return "";
        }
        return code.strip().toUpperCase(Locale.ROOT);
    }
}
