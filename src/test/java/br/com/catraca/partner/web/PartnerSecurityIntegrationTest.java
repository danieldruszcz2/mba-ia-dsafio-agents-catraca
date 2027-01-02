package br.com.catraca.partner.web;

import static br.com.catraca.partner.web.PartnerApiTestSupport.HEADER;
import static br.com.catraca.partner.web.PartnerApiTestSupport.KEY;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertError;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.IntegrationTestBase;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Cadeia de segurança da API (F04.P2, CA-F04-05): a chave vem antes de qualquer outra verificação,
 * em toda rota sob /api/partner/**, sem sessão, sem CSRF e sem redirecionamento; a cadeia web da F01
 * continua igual (a chave não dá acesso a nada dela).
 */
class PartnerSecurityIntegrationTest extends IntegrationTestBase {

    private static final String VALID_BODY = "{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000001\"}";

    /** As três rotas do contrato e uma inexistente. */
    private List<Route> routes() {
        return List.of(
                new Route("GET /api/partner/events", () -> mvc.get().uri("/api/partner/events")),
                new Route("POST /api/partner/events/evt_x/purchases", () -> mvc.post()
                        .uri("/api/partner/events/evt_x/purchases")
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY)),
                new Route("GET /api/partner/tickets/tkt_x", () -> mvc.get().uri("/api/partner/tickets/tkt_x")),
                new Route("GET /api/partner/qualquer", () -> mvc.get().uri("/api/partner/qualquer")),
                new Route("DELETE /api/partner", () -> mvc.delete().uri("/api/partner")));
    }

    @Test
    void semChaveTodaRotaResponde401() {
        for (Route route : routes()) {
            assertError(route.request().exchange(), 401, "unauthorized", route.name() + " sem chave");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "errada", "CATRACA-PARCEIRO-DEMO", "catraca-parceiro-dem", "catraca-parceiro-demo0",
            " catraca-parceiro-demo"})
    void chaveInvalidaEmTodaRotaResponde401(String key) {
        for (Route route : routes()) {
            MvcTestResult result = route.request().header(HEADER, key).exchange();
            assertError(result, 401, "unauthorized", route.name() + " com chave [" + key + "]");
            assertThat(result.getResponse().getHeader("WWW-Authenticate")).isNull();
        }
    }

    @Test
    void semChavePedindoHtmlAindaRespondeJson() {
        MvcTestResult result = mvc.get().uri("/api/partner/events").accept(MediaType.TEXT_HTML).exchange();
        assertError(result, 401, "unauthorized", "GET events com Accept text/html");
    }

    @Test
    void comChaveRotaInexistenteResponde404NotFound() {
        for (String path : List.of("/api/partner/qualquer", "/api/partner", "/api/partner/events/evt_x/outra")) {
            assertError(mvc.get().uri(path).header(HEADER, KEY).exchange(), 404, "not_found", "GET " + path);
        }
    }

    @Test
    void cadeiaDaF01ContinuaIgualComOCabecalhoDaChave() {
        for (String path : List.of("/organizador/eventos", "/meus-ingressos")) {
            MvcTestResult result = mvc.get().uri(path).header(HEADER, KEY).exchange();
            assertThat(result).as(path).hasStatus(302);
            assertThat(URI.create(result.getResponse().getHeader("Location")).getPath()).as(path)
                    .isEqualTo("/entrar");
        }
        assertThat(mvc.get().uri("/")).as("vitrine sem chave").hasStatusOk();
        assertThat(mvc.get().uri("/").header(HEADER, "errada")).as("vitrine com chave errada").hasStatusOk();
        assertThat(mvc.get().uri("/entrar")).as("login sem chave").hasStatusOk();
    }

    @Test
    void postNaCadeiaWebContinuaExigindoCsrfMesmoComAChave() {
        MvcTestResult result = mvc.post().uri("/organizador/eventos").header(HEADER, KEY).exchange();
        assertThat(result.getResponse().getStatus()).isIn(302, 403);
        assertThat(result.getResponse().getStatus()).isNotEqualTo(401);
    }

    private record Route(String name, java.util.function.Supplier<MockMvcRequestBuilder> builder) {
        MockMvcRequestBuilder request() {
            return builder.get();
        }
    }
}
