package br.com.catraca.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RegistrationFormTest {

    private static final String OK_NAME = "Ana";
    private static final String OK_EMAIL = "ana@exemplo.com";
    private static final String OK_PASSWORD = "segredo";

    @Test
    void formularioValidoNaoTemErros() {
        assertThat(new RegistrationForm(OK_NAME, OK_EMAIL, OK_PASSWORD).validate()).isEmpty();
    }

    @Test
    void tudoVazioDaUmaMensagemPorCampoNaOrdem() {
        Map<String, String> errors = new RegistrationForm("", "", "").validate();
        assertThat(errors).containsExactly(
                Map.entry("name", "Informe o nome"),
                Map.entry("email", "Informe o e-mail"),
                Map.entry("password", "A senha deve ter entre 6 e 72 caracteres"));
    }

    @Test
    void nulosSaoComoVazios() {
        assertThat(new RegistrationForm(null, null, null).validate())
                .containsOnlyKeys("name", "email", "password")
                .containsEntry("name", RegistrationForm.NAME_REQUIRED)
                .containsEntry("email", RegistrationForm.EMAIL_REQUIRED)
                .containsEntry("password", RegistrationForm.PASSWORD_LENGTH);
    }

    @Test
    void nome() {
        assertThat(errorsFor("   ", OK_EMAIL, OK_PASSWORD)).containsExactly(Map.entry("name", "Informe o nome"));
        assertThat(errorsFor("a".repeat(100), OK_EMAIL, OK_PASSWORD)).isEmpty();
        assertThat(errorsFor("a".repeat(101), OK_EMAIL, OK_PASSWORD))
                .containsExactly(Map.entry("name", "O nome deve ter até 100 caracteres"));
        assertThat(errorsFor("  " + "a".repeat(100) + "  ", OK_EMAIL, OK_PASSWORD)).as("trim antes de contar").isEmpty();
    }

    @Test
    void nomeContaCaracteresUnicodeNaoUnidadesUtf16() {
        String emoji = "\uD83C\uDFAB";
        assertThat(emoji.length()).isEqualTo(2);
        assertThat(errorsFor(emoji.repeat(100), OK_EMAIL, OK_PASSWORD)).isEmpty();
        assertThat(errorsFor(emoji.repeat(101), OK_EMAIL, OK_PASSWORD)).containsOnlyKeys("name");
        assertThat(errorsFor("é".repeat(100), OK_EMAIL, OK_PASSWORD)).isEmpty();
    }

    @Test
    void nomeNormalizadoComTrim() {
        assertThat(new RegistrationForm("  Ana Souza  ", OK_EMAIL, OK_PASSWORD).normalizedName()).isEqualTo("Ana Souza");
        assertThat(new RegistrationForm(null, OK_EMAIL, OK_PASSWORD).normalizedName()).isEmpty();
    }

    @Test
    void email() {
        assertThat(errorsFor(OK_NAME, "   ", OK_PASSWORD)).containsExactly(Map.entry("email", "Informe o e-mail"));
        assertThat(errorsFor(OK_NAME, "sem-arroba", OK_PASSWORD)).containsExactly(Map.entry("email", "E-mail inválido"));
        assertThat(errorsFor(OK_NAME, "ana@dominio", OK_PASSWORD)).containsExactly(Map.entry("email", "E-mail inválido"));
        assertThat(errorsFor(OK_NAME, "  ANA@Exemplo.COM ", OK_PASSWORD)).isEmpty();
    }

    @Test
    void emailLimite254() {
        assertThat(errorsFor(OK_NAME, emailOfLength(254), OK_PASSWORD)).isEmpty();
        assertThat(errorsFor(OK_NAME, emailOfLength(255), OK_PASSWORD))
                .containsExactly(Map.entry("email", "E-mail inválido"));
    }

    @Test
    void emailNormalizado() {
        assertThat(new RegistrationForm(OK_NAME, "  Ana.Souza@Exemplo.COM ", OK_PASSWORD).normalizedEmail())
                .isEqualTo("ana.souza@exemplo.com");
    }

    @Test
    void senhaLimites() {
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "12345")).containsOnlyKeys("password");
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "123456")).isEmpty();
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "a".repeat(72))).isEmpty();
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "a".repeat(73)))
                .containsExactly(Map.entry("password", "A senha deve ter entre 6 e 72 caracteres"));
    }

    @Test
    void senhaSemTrim() {
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "  abc ")).as("6 caracteres contando espaços").isEmpty();
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "      ")).as("só espaços também conta").isEmpty();
        assertThat(errorsFor(OK_NAME, OK_EMAIL, " abc ")).containsOnlyKeys("password");
    }

    @Test
    void senhaDe72CaracteresComMaisDe72BytesERecusada() {
        String accented = "é".repeat(40);
        assertThat(accented.getBytes(StandardCharsets.UTF_8)).hasSize(80);
        assertThat(errorsFor(OK_NAME, OK_EMAIL, accented))
                .containsExactly(Map.entry("password", "A senha deve ter entre 6 e 72 caracteres"));
        String mixed = "a".repeat(71) + "é";
        assertThat(mixed).hasSize(72);
        assertThat(errorsFor(OK_NAME, OK_EMAIL, mixed)).containsOnlyKeys("password");
        assertThat(errorsFor(OK_NAME, OK_EMAIL, "é".repeat(36))).as("72 bytes").isEmpty();
    }

    @Test
    void todasAsViolacoesDeUmaVez() {
        assertThat(errorsFor("a".repeat(101), "x@", "123")).containsExactly(
                Map.entry("name", "O nome deve ter até 100 caracteres"),
                Map.entry("email", "E-mail inválido"),
                Map.entry("password", "A senha deve ter entre 6 e 72 caracteres"));
    }

    private static Map<String, String> errorsFor(String name, String email, String password) {
        return new RegistrationForm(name, email, password).validate();
    }

    /** E-mail válido com o tamanho pedido (parte local de 64, rótulos de domínio de até 63). */
    static String emailOfLength(int length) {
        int last = length - 64 - 1 - 63 - 1 - 63 - 1 - 4;
        String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(last) + ".com";
        assertThat(email).hasSize(length);
        return email;
    }
}
