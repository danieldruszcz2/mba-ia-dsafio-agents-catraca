package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.sales.PurchaseResult.InvalidRequest.Field;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Regras de entrada da spec F03, seção 8: cartão com exatamente 16 dígitos ASCII, e-mail @NotBlank @Email. */
class PurchaseValidatorTest {

    private static final String VALID_CARD = "4000000000000001";
    private static final String VALID_EMAIL = "ana@example.com";

    private static ValidatorFactory factory;
    private static PurchaseValidator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.byDefaultProvider().configure()
                .messageInterpolator(new ParameterMessageInterpolator())
                .buildValidatorFactory();
        validator = new PurchaseValidator(factory.getValidator());
    }

    @AfterAll
    static void closeFactory() {
        factory.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4000000000000001", "0000000000000000", "9999999999999999", "4000000000000003"})
    void cartaoCom16DigitosEValido(String card) {
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", VALID_EMAIL, card))).isEmpty();
        assertThat(validator.invalidFields(PurchaseCommand.storefront("evt_x", 1L, VALID_EMAIL, card))).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "400000000000001",        // 15 dígitos
            "40000000000000011",      // 17 dígitos
            "400000000000000A",       // letra
            "4000 0000 0000 0001",    // espaços (D5: sem normalização)
            "4000-0000-0000-0001",    // hífens
            " 4000000000000001",      // espaço na ponta
            "4000000000000001 ",
            "\u0664\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0661", // dígitos não ASCII
            "                "})
    void cartaoSem16DigitosEInvalido(String card) {
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", VALID_EMAIL, card)))
                .containsExactly(Field.CARD_NUMBER);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "sem-arroba", "ana@", "@example.com", "ana@@example.com", "ana @example.com",
            "ana@exam ple.com"})
    void emailInvalido(String email) {
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", email, VALID_CARD)))
                .containsExactly(Field.BUYER_EMAIL);
    }

    @Test
    void emailSemNormalizacao() {
        // Sem trim: espaço nas pontas é recusado, como o resto da entrada crua.
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", " ana@example.com", VALID_CARD)))
                .containsExactly(Field.BUYER_EMAIL);
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", "Ana.Silva@Example.COM", VALID_CARD)))
                .isEmpty();
    }

    @Test
    void osDoisCamposInvalidos() {
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", null, null)))
                .containsExactlyInAnyOrder(Field.BUYER_EMAIL, Field.CARD_NUMBER);
        assertThat(validator.invalidFields(PurchaseCommand.partner("evt_x", "x", "123")))
                .containsExactlyInAnyOrder(Field.BUYER_EMAIL, Field.CARD_NUMBER);
    }

    @Test
    void eventoNaoEValidadoAqui() {
        // eventId nulo ou em branco é EventNotAvailable (ordem 2), não erro de corpo.
        assertThat(validator.invalidFields(PurchaseCommand.partner(null, VALID_EMAIL, VALID_CARD))).isEmpty();
        assertThat(validator.invalidFields(PurchaseCommand.partner("  ", VALID_EMAIL, VALID_CARD))).isEmpty();
    }
}
