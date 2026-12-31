package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.Test;

class OrganizerHomeIntegrationTest extends IntegrationTestBase {

    @Test
    void areaDoOrganizadorComSaudacaoELinkParaMeusEventos() {
        BrowserSession browser = newBrowser();
        browser.loginAs(testUsers.organizerA());
        assertThat(browser.get("/organizador")).hasStatusOk().bodyText()
                .contains("<title>Organizador · Catraca</title>")
                .contains("<h1>Área do organizador</h1>")
                .contains("<p id=\"saudacao\">Olá, Organizador A</p>")
                .contains("<a id=\"link-meus-eventos\" href=\"/organizador/eventos\">Meus eventos</a>");
    }

    @Test
    void saudacaoComONomeDeCadaOrganizador() {
        assertThat(mvc.get().uri("/organizador").with(testUsers.as(testUsers.organizerB()))).hasStatusOk().bodyText()
                .contains("Olá, Organizador B");
        var other = testUsers.newOrganizer();
        assertThat(mvc.get().uri("/organizador").with(testUsers.as(other))).hasStatusOk().bodyText()
                .contains("Olá, " + other.name());
    }

    @Test
    void nomeEEscapado() {
        var organizer = testUsers.create("Ana <b>&</b>", "ana.org@teste.catraca", "catraca123",
                br.com.catraca.domain.Role.ORGANIZER);
        assertThat(mvc.get().uri("/organizador").with(testUsers.as(organizer))).hasStatusOk().bodyText()
                .contains("Olá, Ana &lt;b&gt;&amp;&lt;/b&gt;");
    }
}
