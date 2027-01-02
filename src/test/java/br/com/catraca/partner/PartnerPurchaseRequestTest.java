package br.com.catraca.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Corpo da compra (D1): objeto JSON com strings; ausente/null → null; outro tipo → 422; sem normalização. */
class PartnerPurchaseRequestTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void stringsViramOsValoresExatos() {
        PartnerPurchaseRequest request = from("{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000001\"}");
        assertThat(request.buyerEmail()).isEqualTo("ana@example.com");
        assertThat(request.cardNumber()).isEqualTo("4000000000000001");
    }

    @Test
    void valoresSemTrimNemNormalizacao() {
        PartnerPurchaseRequest request = from(
                "{\"buyerEmail\":\" Ana@Example.com \",\"cardNumber\":\"4000 0000-0000 0001\"}");
        assertThat(request.buyerEmail()).isEqualTo(" Ana@Example.com ");
        assertThat(request.cardNumber()).isEqualTo("4000 0000-0000 0001");
        assertThat(from("{\"buyerEmail\":\"\",\"cardNumber\":\"\"}"))
                .isEqualTo(new PartnerPurchaseRequest("", ""));
    }

    @Test
    void campoAusenteOuNullViraNull() {
        assertThat(from("{}")).isEqualTo(new PartnerPurchaseRequest(null, null));
        assertThat(from("{\"cardNumber\":\"4000000000000001\"}"))
                .isEqualTo(new PartnerPurchaseRequest(null, "4000000000000001"));
        assertThat(from("{\"buyerEmail\":\"ana@example.com\"}"))
                .isEqualTo(new PartnerPurchaseRequest("ana@example.com", null));
        assertThat(from("{\"buyerEmail\":null,\"cardNumber\":null}")).isEqualTo(new PartnerPurchaseRequest(null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"4000000000000001", "true", "false", "{}", "{\"n\":\"4000000000000001\"}", "[]",
            "[\"4000000000000001\"]", "1.5"})
    void cartaoQueNaoEStringELancaExcecao(String value) {
        assertThatThrownBy(() -> from("{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":" + value + "}"))
                .isInstanceOf(InvalidPartnerRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "true", "{}", "[]", "[\"ana@example.com\"]"})
    void emailQueNaoEStringLancaExcecao(String value) {
        assertThatThrownBy(() -> from("{\"buyerEmail\":" + value + ",\"cardNumber\":\"4000000000000001\"}"))
                .isInstanceOf(InvalidPartnerRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000001\"}]",
            "\"x\"", "1", "true", "null"})
    void corpoQueNaoEObjetoLancaExcecao(String body) {
        assertThatThrownBy(() -> from(body)).isInstanceOf(InvalidPartnerRequestException.class);
    }

    @Test
    void corpoNuloLancaExcecao() {
        assertThatThrownBy(() -> PartnerPurchaseRequest.from(null)).isInstanceOf(InvalidPartnerRequestException.class);
    }

    @Test
    void camposExtrasSaoIgnorados() {
        PartnerPurchaseRequest request = from("{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000001\","
                + "\"origem\":\"parceiro-x\",\"quantidade\":3,\"extra\":{\"a\":[1,2]}}");
        assertThat(request).isEqualTo(new PartnerPurchaseRequest("ana@example.com", "4000000000000001"));
    }

    @Test
    void excecaoNaoCarregaDadosDoCorpo() {
        InvalidPartnerRequestException exception = new InvalidPartnerRequestException();
        assertThat(exception.getMessage()).doesNotContain("4000").doesNotContain("@");
        assertThat(exception.getStackTrace()).isEmpty();
    }

    @Test
    void toStringMascaraOCartao() {
        assertThat(new PartnerPurchaseRequest("ana@example.com", "4000000000000001").toString())
                .contains("************0001").doesNotContain("4000000000000001");
        assertThat(new PartnerPurchaseRequest(null, null).toString()).contains("cardNumber=null");
        assertThat(new PartnerPurchaseRequest("a", "123").toString()).contains("cardNumber=***");
    }

    private static PartnerPurchaseRequest from(String json) {
        JsonNode node = JSON.readTree(json);
        return PartnerPurchaseRequest.from(node);
    }
}
