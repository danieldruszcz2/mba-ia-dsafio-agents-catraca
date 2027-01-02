package br.com.catraca.partner.web;

import static br.com.catraca.partner.web.PartnerApiTestSupport.HEADER;
import static br.com.catraca.partner.web.PartnerApiTestSupport.KEY;
import static br.com.catraca.partner.web.PartnerApiTestSupport.assertError;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import br.com.catraca.partner.PartnerEventQuery;
import br.com.catraca.partner.PartnerTicketQuery;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseService;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Erros fora do caminho feliz (D3, D7): rota e método inexistentes → 404 not_found; erro inesperado
 * → 500 internal_error; o Accept não muda o formato; e um advice global com
 * {@code @ExceptionHandler(Exception.class)} não captura as exceções da API (precedência do advice da F04).
 */
@Import(PartnerApiErrorsIntegrationTest.GlobalTestAdvice.class)
class PartnerApiErrorsIntegrationTest extends IntegrationTestBase {

    static final String GLOBAL_BODY = "advice global";

    @MockitoBean
    PurchaseService purchaseService;
    @MockitoBean
    PartnerTicketQuery partnerTicketQuery;
    @MockitoBean
    PartnerEventQuery partnerEventQuery;

    @Test
    void rotaInexistenteEMetodoErradoRespondem404NotFound() {
        List<MvcTestResult> results = List.of(
                mvc.get().uri("/api/partner/rota-inexistente").header(HEADER, KEY).exchange(),
                mvc.get().uri("/api/partner/events/evt_x").header(HEADER, KEY).exchange(),
                mvc.get().uri("/api/partner/events/").header(HEADER, KEY).exchange(),
                mvc.delete().uri("/api/partner/events").header(HEADER, KEY).exchange(),
                mvc.put().uri("/api/partner/events").header(HEADER, KEY).exchange(),
                mvc.post().uri("/api/partner/events").header(HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                        .content("{}").exchange(),
                mvc.post().uri("/api/partner/tickets/x").header(HEADER, KEY).exchange(),
                mvc.get().uri("/api/partner/events/evt_x/purchases").header(HEADER, KEY).exchange(),
                mvc.patch().uri("/api/partner/tickets/tkt_x").header(HEADER, KEY).exchange());
        for (MvcTestResult result : results) {
            String description = result.getRequest().getMethod() + " " + result.getRequest().getRequestURI();
            assertError(result, 404, "not_found", description);
        }
    }

    @Test
    void pedirHtmlNaoMudaOFormatoDoErro() {
        assertError(mvc.get().uri("/api/partner/rota-inexistente").header(HEADER, KEY).accept(MediaType.TEXT_HTML)
                .exchange(), 404, "not_found", "rota inexistente com Accept text/html");
        when(partnerTicketQuery.find(any())).thenReturn(java.util.Optional.empty());
        assertError(mvc.get().uri("/api/partner/tickets/tkt_x").header(HEADER, KEY).accept(MediaType.TEXT_HTML)
                .exchange(), 404, "ticket_not_found", "ingresso inexistente com Accept text/html");
        assertError(mvc.post().uri("/api/partner/events/evt_x/purchases").header(HEADER, KEY)
                .accept(MediaType.TEXT_HTML).contentType(MediaType.TEXT_PLAIN).content("x").exchange(),
                422, "invalid_request", "corpo inválido com Accept text/html");
    }

    @Test
    void erroInesperadoNaCompraResponde500InternalErrorEmJson() {
        when(purchaseService.purchase(any(PurchaseCommand.class)))
                .thenThrow(new RuntimeException("falha simulada na compra"));

        MvcTestResult result = mvc.post().uri("/api/partner/events/evt_x/purchases").header(HEADER, KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buyerEmail\":\"ana@example.com\",\"cardNumber\":\"4000000000000001\"}")
                .accept(MediaType.TEXT_HTML)
                .exchange();

        assertError(result, 500, "internal_error", "compra com falha interna");
        assertThat(PartnerApiTestSupport.body(result)).doesNotContain("falha simulada").doesNotContain(GLOBAL_BODY);
    }

    @Test
    void erroInesperadoNaListagemENaConsultaResponde500() {
        when(partnerEventQuery.listOnSale()).thenThrow(new IllegalStateException("falha simulada na listagem"));
        when(partnerTicketQuery.find(any())).thenThrow(new IllegalStateException("falha simulada na consulta"));

        assertError(mvc.get().uri("/api/partner/events").header(HEADER, KEY).exchange(), 500, "internal_error",
                "listagem com falha interna");
        assertError(mvc.get().uri("/api/partner/tickets/tkt_x").header(HEADER, KEY).exchange(), 500,
                "internal_error", "consulta com falha interna");
    }

    @Test
    void adviceGlobalDeTesteEstaAtivoForaDaApi() {
        // Prova que o advice global está carregado neste contexto: numa rota de teste fora da API
        // (FailingTestPagesController, da F01) é ele que responde.
        MvcTestResult result = mvc.get().uri("/teste/falha")
                .with(testUsers.as(testUsers.participant())).exchange();
        assertThat(result.getResponse().getStatus()).isEqualTo(418);
        assertThat(PartnerApiTestSupport.body(result)).isEqualTo(GLOBAL_BODY);
    }

    /**
     * Advice global (sem restrição de pacote) com {@code @ExceptionHandler(Exception.class)} e prioridade
     * alta: se vencesse o da F04, as respostas acima sairiam com 418 e "advice global". Entra só neste
     * contexto (@Import); @TestComponent e a classe aninhada o tiram da varredura dos outros testes.
     */
    @TestComponent
    @RestControllerAdvice
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    public static class GlobalTestAdvice {

        @ExceptionHandler(Exception.class)
        public ResponseEntity<String> any(Exception exception) {
            return ResponseEntity.status(418).contentType(MediaType.TEXT_PLAIN).body(GLOBAL_BODY);
        }
    }
}
