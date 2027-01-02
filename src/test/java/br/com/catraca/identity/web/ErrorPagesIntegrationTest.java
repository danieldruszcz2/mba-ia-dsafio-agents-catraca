package br.com.catraca.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.IntegrationTestBase;
import br.com.catraca.testsupport.TestUsers;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Páginas de erro. O MockMvc não encaminha para /error, então os corpos são testados chamando
 * GET /error com o atributo de status; o 500 de ponta a ponta usa o servidor de verdade.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ErrorPagesIntegrationTest extends IntegrationTestBase {

    private static final String STATUS = "jakarta.servlet.error.status_code";
    private static final String EXCEPTION = "jakarta.servlet.error.exception";

    @LocalServerPort
    int port;

    @Test
    void pagina403() throws IOException {
        MvcTestResult result = error(403, MediaType.TEXT_HTML_VALUE);
        assertThat(result).hasStatus(403).bodyText()
                .contains("<h1>Acesso negado</h1>")
                .contains("<p>Você não tem permissão para acessar esta página</p>")
                .contains("id=\"nav\"");
        assertSingleOccurrence(result, "Acesso negado");
    }

    @Test
    void pagina404() throws IOException {
        MvcTestResult result = error(404, MediaType.TEXT_HTML_VALUE);
        assertThat(result).hasStatus(404).bodyText()
                .contains("<h1>Página não encontrada</h1>")
                .contains("href=\"/\"")
                .contains("id=\"nav\"");
        assertSingleOccurrence(result, "Página não encontrada");
    }

    @Test
    void pagina500SemStackTraceNemMensagem() {
        MvcTestResult result = mvc.get().uri("/error")
                .requestAttr(STATUS, 500)
                .requestAttr(EXCEPTION, new IllegalStateException(FailingTestPagesController.SECRET))
                .accept(MediaType.TEXT_HTML).exchange();
        assertThat(result).hasStatus(500).bodyText()
                .contains("<h1>Algo deu errado</h1>")
                .contains("id=\"nav\"")
                .doesNotContain(FailingTestPagesController.SECRET)
                .doesNotContain("IllegalStateException")
                .doesNotContain("at br.com.catraca");
    }

    @Test
    void htmlTambemParaAcceptQualquerOuSemAccept() {
        assertThat(error(404, MediaType.ALL_VALUE)).hasStatus(404).bodyText().contains("<h1>Página não encontrada</h1>");
        assertThat(mvc.get().uri("/error").requestAttr(STATUS, 403)).hasStatus(403).bodyText()
                .contains("<h1>Acesso negado</h1>");
    }

    @Test
    void jsonSoParaQuemPedeJson() {
        MvcTestResult result = error(404, MediaType.APPLICATION_JSON_VALUE);
        assertThat(result).hasStatus(404);
        assertThat(result).contentType().isCompatibleWith(MediaType.APPLICATION_JSON);
        assertThat(result).bodyText().contains("\"status\":404").doesNotContain("<html");
    }

    @Test
    void paginaDeErroUsaOLayoutComONavegadorLogado() {
        CurrentUser participant = testUsers.participant();
        MvcTestResult result = mvc.get().uri("/error").requestAttr(STATUS, 403).with(testUsers.as(participant))
                .accept(MediaType.TEXT_HTML).exchange();
        assertThat(result).hasStatus(403).bodyText()
                .contains("id=\"nav-sair\"")
                .contains("id=\"nav-meus-ingressos\"")
                .doesNotContain("id=\"nav-entrar\"");
    }

    @Test
    void controllerQueLancaExcecaoResultaEm500NoServidor() throws Exception {
        CurrentUser participant = testUsers.newParticipant();
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String token = send(client, get("/csrf")).body();
        HttpResponse<String> login = send(client, HttpRequest.newBuilder(uri("/entrar"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("email=" + encode(participant.email())
                        + "&password=" + encode(TestUsers.PASSWORD) + "&_csrf=" + encode(token)))
                .build());
        assertThat(login.statusCode()).isEqualTo(302);

        HttpResponse<String> failure = send(client, get("/teste/falha"));

        assertThat(failure.statusCode()).isEqualTo(500);
        assertThat(failure.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(failure.body())
                .contains("<h1>Algo deu errado</h1>")
                .contains("id=\"nav-sair\"")
                .doesNotContain(FailingTestPagesController.SECRET)
                .doesNotContain("IllegalStateException")
                .doesNotContain("at br.com.catraca");
    }

    @Test
    void forbiddenDoSpringSecurityNoServidorRenderizaAPagina403() throws Exception {
        CurrentUser participant = testUsers.newParticipant();
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String token = send(client, get("/csrf")).body();
        send(client, HttpRequest.newBuilder(uri("/entrar"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("email=" + encode(participant.email())
                        + "&password=" + encode(TestUsers.PASSWORD) + "&_csrf=" + encode(token)))
                .build());

        HttpResponse<String> denied = send(client, get("/organizador"));

        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(denied.body()).contains("<h1>Acesso negado</h1>");
        HttpResponse<String> missing = send(client, get("/pagina-que-nao-existe"));
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("<h1>Página não encontrada</h1>");
    }

    private MvcTestResult error(int status, String accept) {
        return mvc.get().uri("/error").requestAttr(STATUS, status).accept(accept).exchange();
    }

    private static void assertSingleOccurrence(MvcTestResult result, String text) throws IOException {
        long lines = result.getResponse().getContentAsString(StandardCharsets.UTF_8).lines()
                .filter(line -> line.contains(text)).count();
        assertThat(lines).as("linhas com '%s'", text).isEqualTo(1);
    }

    private HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).GET().build();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
