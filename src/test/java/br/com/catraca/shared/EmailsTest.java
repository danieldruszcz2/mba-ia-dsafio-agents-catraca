package br.com.catraca.shared;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import java.util.List;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EmailsTest {

    private static final Validator VALIDATOR = Validation.byDefaultProvider().configure()
            .messageInterpolator(new ParameterMessageInterpolator())
            .buildValidatorFactory().getValidator();

    record Compra(@Email String email) {
    }

    @Test
    void normalizaEspacosMaiusculasENulo() {
        assertThat(Emails.normalize("  Ana.Silva@Exemplo.COM  ")).isEqualTo("ana.silva@exemplo.com");
        assertThat(Emails.normalize("\tANA@B.CO\n")).isEqualTo("ana@b.co");
        assertThat(Emails.normalize(null)).isEmpty();
        assertThat(Emails.normalize("   ")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a@b.co", "ana.silva+x@exemplo.com.br", "organizador.a@catraca.test", "x_y-z@sub.dominio.org"})
    void validos(String email) {
        assertThat(Emails.isValid(email)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sem-arroba", "a@semtld", "a@b.", "a b@c.de", "a@b c.de", "@b.co", "a@.co", "a@@b.co", ""})
    void invalidos(String email) {
        assertThat(Emails.isValid(email)).isFalse();
    }

    @Test
    void nuloEMaisDe254CaracteresSaoInvalidos() {
        assertThat(Emails.isValid(null)).isFalse();
        assertThat(Emails.isValid(ofLength(254))).isTrue();
        assertThat(Emails.isValid(ofLength(255))).isFalse();
    }

    /** E-mail válido com o tamanho pedido (parte local de 64, rótulos de domínio de até 63). */
    static String ofLength(int length) {
        String local = "a".repeat(64);
        int last = length - 64 - 1 - 63 - 1 - 63 - 1 - 4;
        String email = local + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(last) + ".com";
        assertThat(email).hasSize(length);
        return email;
    }

    @Test
    void todoValidoTambemPassaNoArrobaEmail() {
        List<String> candidatos = List.of("a@b.co", "ana.silva+x@exemplo.com.br", "a.b@c.d.e", "a@b.c.", "a..b@c.de",
                ".a@b.co", "a@-b.co", "a@b-.co", "a@b_c.co", "\"a b\"@c.de", "a@[127.0.0.1]", "a@b.co.", "ação@b.co",
                "a@ção.com.br", "a@b..co", "a(b)@c.de");
        for (String email : candidatos) {
            if (Emails.isValid(email)) {
                assertThat(VALIDATOR.validate(new Compra(email))).as("@Email para %s", email).isEmpty();
            }
        }
    }
}
