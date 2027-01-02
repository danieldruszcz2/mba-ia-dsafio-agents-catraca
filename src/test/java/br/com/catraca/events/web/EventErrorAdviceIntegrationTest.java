package br.com.catraca.events.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Respostas 404 e 409 do advice global da F02 (R13, R11; CA-F02-08). */
class EventErrorAdviceIntegrationTest extends IntegrationTestBase {

    @Test
    void naoEncontradoResponde404ComAMensagemELinkParaMeusEventos() {
        MvcTestResult result = mvc.get().uri("/organizador/teste-eventos/nao-encontrado")
                .with(testUsers.as(testUsers.organizerA())).exchange();
        assertThat(result).hasStatus(404).hasViewName("events/nao-encontrado").bodyText()
                .contains("<title>Evento não encontrado · Catraca</title>")
                .contains("Evento não encontrado.")
                .contains("href=\"/organizador/eventos\"");
    }

    @Test
    void eventoDeOutroOrganizadorResponde404SemNenhumDadoDoEvento() {
        CurrentUser a = testUsers.organizerA();
        Event event = fixtures.draftEvent(a.id());
        String path = "/organizador/teste-eventos/" + event.getId() + "/dono";

        assertThat(mvc.get().uri(path).with(testUsers.as(a))).hasStatusOk().bodyText()
                .isEqualTo("dono de Evento de teste");

        MvcTestResult other = mvc.get().uri(path).with(testUsers.as(testUsers.organizerB())).exchange();
        assertThat(other).hasStatus(404).bodyText()
                .contains("Evento não encontrado.")
                .doesNotContain(event.getId())
                .doesNotContain("Evento de teste")
                .doesNotContain("Local de teste")
                .doesNotContain("100,00");

        MvcTestResult missing = mvc.get().uri("/organizador/teste-eventos/evt_zzzzzzzz/dono")
                .with(testUsers.as(testUsers.organizerB())).exchange();
        assertThat(missing).hasStatus(404).bodyText().doesNotContain("evt_zzzzzzzz");
        assertThat(withoutCsrf(body(missing))).as("mesma resposta para inexistente e alheio")
                .isEqualTo(withoutCsrf(body(other)));
    }

    @Test
    void canceladoResponde409ComAMensagemELinkParaAGestao() {
        MvcTestResult result = mvc.get().uri("/organizador/teste-eventos/evt_abcd1234/cancelado")
                .with(testUsers.as(testUsers.organizerA())).exchange();
        assertThat(result).hasStatus(409).hasViewName("events/cancelado").bodyText()
                .contains("<title>Evento cancelado · Catraca</title>")
                .contains("Evento cancelado não pode ser editado nem publicado.")
                .contains("href=\"/organizador/eventos/evt_abcd1234\"");
    }

    @Test
    void asDuasPaginasRenderizamOLayoutComOOrganizadorLogado() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.organizerA());
        for (String path : new String[] {"/organizador/teste-eventos/nao-encontrado",
                "/organizador/teste-eventos/evt_abcd1234/cancelado"}) {
            MvcTestResult result = browser.get(path);
            assertThat(result.getResponse().getStatus()).as(path).isIn(404, 409);
            assertThat(result).bodyText().as(path)
                    .contains("id=\"nav\"")
                    .contains("id=\"nav-organizador\"")
                    .contains("id=\"nav-sair\"")
                    .doesNotContain("id=\"nav-entrar\"");
        }
    }

    private static String withoutCsrf(String html) {
        return html.replaceAll("name=\"_csrf\" value=\"[^\"]*\"", "name=\"_csrf\"");
    }

    private static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
