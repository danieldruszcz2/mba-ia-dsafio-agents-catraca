package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Regras de rota da cadeia web (spec F01.P3). Só as negações da cadeia e o acesso público:
 * o status das rotas que outras features entregam não é afirmado aqui.
 */
class AccessControlIntegrationTest extends IntegrationTestBase {

    private static final List<String> ORGANIZER_ROUTES =
            List.of("/organizador", "/organizador/eventos", "/organizador/eventos/novo", "/organizador/x/y");

    @Test
    void visitanteVaiParaOLoginNasRotasProtegidas() {
        for (String route : List.of("/organizador", "/organizador/eventos", "/organizador/x/y", "/meus-ingressos",
                "/meus-ingressos/tkt_x", "/rota-desconhecida")) {
            MvcTestResult result = mvc.get().uri(route).exchange();
            assertThat(result).as(route).hasStatus(302);
            assertThat(redirectPath(result)).as(route).isEqualTo("/entrar");
        }
    }

    @Test
    void visitanteQueTentaComprarVaiParaOLogin() {
        MvcTestResult result = mvc.post().uri("/eventos/evt_x/comprar").with(csrf()).exchange();
        assertThat(result).hasStatus(302);
        assertThat(redirectPath(result)).isEqualTo("/entrar");
    }

    @Test
    void visitantePostNaAreaDoOrganizadorComTokenVaiParaOLogin() {
        MvcTestResult result = mvc.post().uri("/organizador/eventos").param("name", "Invasor").with(csrf()).exchange();
        assertThat(result).hasStatus(302);
        assertThat(redirectPath(result)).isEqualTo("/entrar");
    }

    @Test
    void participanteRecebe403NaAreaDoOrganizador() {
        CurrentUser participant = testUsers.participant();
        for (String route : ORGANIZER_ROUTES) {
            assertThat(mvc.get().uri(route).with(testUsers.as(participant))).as("GET " + route).hasStatus(403);
            assertThat(mvc.post().uri(route).with(testUsers.as(participant)).with(csrf()))
                    .as("POST " + route).hasStatus(403);
        }
    }

    @Test
    void organizadorRecebe403EmMeusIngressosENaCompra() {
        CurrentUser organizer = testUsers.organizerA();
        assertThat(mvc.get().uri("/meus-ingressos").with(testUsers.as(organizer))).hasStatus(403);
        assertThat(mvc.get().uri("/meus-ingressos/tkt_x").with(testUsers.as(organizer))).hasStatus(403);
        assertThat(mvc.post().uri("/eventos/evt_x/comprar").with(testUsers.as(organizer)).with(csrf()))
                .hasStatus(403);
    }

    @Test
    void outroOrganizadorTambemPassaPelaRegraDoPapel() {
        CurrentUser organizer = testUsers.newOrganizer();
        for (String route : ORGANIZER_ROUTES) {
            assertThat(mvc.get().uri(route).with(testUsers.as(organizer)).exchange().getResponse().getStatus())
                    .as(route).isNotIn(302, 403);
        }
    }

    @Test
    void vitrineEPaginaDoEventoSaoPublicasParaQualquerPapel() {
        List<CurrentUser> users = List.of(testUsers.participant(), testUsers.organizerA());
        assertThat(mvc.get().uri("/")).as("/ visitante").hasStatusOk();
        for (CurrentUser user : users) {
            assertThat(mvc.get().uri("/").with(testUsers.as(user))).as("/ " + user.role()).hasStatusOk();
        }
        assertNotRedirectedToLogin(mvc.get().uri("/").exchange(), "/ visitante");
        assertNotRedirectedToLogin(mvc.get().uri("/eventos/evt_inexistente").exchange(), "/eventos visitante");
        for (CurrentUser user : users) {
            assertNotRedirectedToLogin(mvc.get().uri("/").with(testUsers.as(user)).exchange(), "/ " + user.role());
            assertNotRedirectedToLogin(mvc.get().uri("/eventos/evt_inexistente").with(testUsers.as(user)).exchange(),
                    "/eventos " + user.role());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/entrar", "/csrf", "/actuator/health", "/css/app.css"})
    void rotasPublicas(String route) {
        MvcTestResult result = mvc.get().uri(route).exchange();
        assertThat(result.getResponse().getStatus()).as(route).isEqualTo(200);
    }

    @Test
    void apiDeParceirosNaoPassaPelaCadeiaWeb() {
        MvcTestResult get = mvc.get().uri("/api/partner/events").exchange();
        assertNotRedirectedToLogin(get, "GET /api/partner/events");
        MvcTestResult post = mvc.post().uri("/api/partner/x").exchange();
        assertThat(post.getResponse().getStatus()).as("POST sem CSRF").isNotEqualTo(403);
        assertNotRedirectedToLogin(post, "POST /api/partner/x");
    }

    private static void assertNotRedirectedToLogin(MvcTestResult result, String description) {
        int status = result.getResponse().getStatus();
        String location = result.getResponse().getHeader("Location");
        assertThat(status).as(description).isNotEqualTo(302);
        assertThat(location == null ? "" : location).as(description).doesNotContain("/entrar");
    }

    private static String redirectPath(MvcTestResult result) {
        return URI.create(result.getResponse().getHeader("Location")).getPath();
    }
}
