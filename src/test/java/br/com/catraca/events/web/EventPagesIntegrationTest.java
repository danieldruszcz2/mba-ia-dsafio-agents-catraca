package br.com.catraca.events.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.BrowserSession;
import br.com.catraca.testsupport.IntegrationTestBase;
import br.com.catraca.testsupport.TestUsers;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Páginas da F02 com Spring Security ativo (spec F02, seção 7): lista, criação, CX-01.
 * Servidor real (RANDOM_PORT) só para a página "Acesso negado", que o MockMvc não renderiza.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class EventPagesIntegrationTest extends IntegrationTestBase {

    private static final String FUTURO = "2030-12-05T21:00";
    private static final Pattern EVENT_LOCATION = Pattern.compile("^/organizador/eventos/(evt_[a-z0-9]{8})$");

    @LocalServerPort
    int port;

    private CurrentUser a;
    private CurrentUser b;

    @BeforeEach
    void setUp() {
        a = testUsers.organizerA();
        b = testUsers.organizerB();
    }

    // ---------------------------------------------------------------- lista

    @Test
    void listaVaziaMostraOTexto() {
        MvcTestResult result = get(a, "/organizador/eventos");
        assertThat(result).hasStatusOk().bodyText()
                .contains("<title>Meus eventos · Catraca</title>")
                .contains("<h1>Meus eventos</h1>")
                .contains("<a id=\"acao-novo-evento\" href=\"/organizador/eventos/novo\">Novo evento</a>")
                .contains("<p id=\"lista-vazia\">Você ainda não tem eventos.</p>")
                .doesNotContain("id=\"lista-eventos\"");
    }

    @Test
    void listaSoOsPropriosEmTodosOsStatusComRotulosEOrdemPorData() {
        Instant now = clock.instant();
        clock.setInstant(now.plus(Duration.ofDays(3)));
        Event cancelled = fixtures.cancelledEvent(a.id(), 5, 10000);
        clock.setInstant(now.plus(Duration.ofDays(1)));
        Event published = fixtures.publishedEvent(a.id());
        clock.setInstant(now);
        Event draft = fixtures.draftEvent(a.id());
        Event others = fixtures.publishedEvent(b.id());

        String body = body(get(a, "/organizador/eventos"));

        assertThat(body).contains("id=\"lista-eventos\"").doesNotContain("id=\"lista-vazia\"")
                .doesNotContain(others.getId());
        assertThat(rowIds(body)).containsExactly(draft.getId(), published.getId(), cancelled.getId());
        assertThat(row(body, draft.getId()))
                .contains("<a href=\"/organizador/eventos/" + draft.getId() + "\">Evento de teste</a>")
                .contains("<td data-col=\"inicio\">29/01/2027 12:00</td>")
                .contains("<td data-col=\"local\">Local de teste</td>")
                .contains("<td data-col=\"status\">rascunho</td>");
        assertThat(row(body, published.getId())).contains("<td data-col=\"status\">publicado</td>")
                .contains("<td data-col=\"inicio\">30/01/2027 12:00</td>");
        assertThat(row(body, cancelled.getId())).contains("<td data-col=\"status\">cancelado</td>");

        assertThat(rowIds(body(get(b, "/organizador/eventos")))).containsExactly(others.getId());
    }

    @Test
    void nomeELocalSaoEscapados() {
        MvcTestResult created = post(a, "/organizador/eventos", "name=<b>Show & cia</b>", "startsAt=" + FUTURO,
                "venue=\"Bar\" <i>", "capacity=5", "price=100");
        assertThat(created).hasStatus(302);
        assertThat(get(a, "/organizador/eventos")).bodyText()
                .contains("&lt;b&gt;Show &amp; cia&lt;/b&gt;")
                .contains("&quot;Bar&quot; &lt;i&gt;")
                .doesNotContain("<b>Show");
    }

    // ---------------------------------------------------------------- novo e criar

    @Test
    void formularioNovoVazioComOsCincoCamposECsrf() {
        assertThat(get(a, "/organizador/eventos/novo")).hasStatusOk().bodyText()
                .contains("<title>Novo evento · Catraca</title>")
                .contains("<h1 id=\"form-titulo\">Novo evento</h1>")
                .contains("action=\"/organizador/eventos\"")
                .contains("method=\"post\"")
                .contains("name=\"_csrf\"")
                .containsPattern("type=\"text\"[^>]*name=\"name\"")
                .containsPattern("type=\"datetime-local\"[^>]*name=\"startsAt\"")
                .containsPattern("type=\"text\"[^>]*name=\"venue\"")
                .containsPattern("type=\"number\"[^>]*name=\"capacity\"")
                .containsPattern("type=\"text\"[^>]*name=\"price\"[^>]*inputmode=\"decimal\"")
                .doesNotContain("class=\"erro\"");
    }

    @Test
    void criarValidoRedirecionaParaAPaginaDeGestaoDoEventoNovo() {
        BrowserSession browser = newBrowser();
        browser.loginAs(a);
        MvcTestResult result = browser.post("/organizador/eventos", "name=Jazz no Porão", "startsAt=" + FUTURO,
                "venue=Porão", "capacity=5", "price=100,00");

        assertThat(result).hasStatus(302);
        String id = eventIdFrom(result);
        assertThat(jdbc.queryForMap("""
                select organizer_id, name, venue, capacity, price_cents, status, published_at
                from events where id = ?""", id))
                .containsEntry("organizer_id", a.id()).containsEntry("name", "Jazz no Porão")
                .containsEntry("venue", "Porão").containsEntry("capacity", 5).containsEntry("price_cents", 10000L)
                .containsEntry("status", "DRAFT").containsEntry("published_at", null);
    }

    @Test
    void criarInvalidoResponde422ComCadaMensagemEValoresPreservados() {
        Map<String, String> cases = Map.ofEntries(
                Map.entry("capacity=2.5", "A lotação deve ser um número inteiro maior ou igual a 1."),
                Map.entry("capacity=0", "A lotação deve ser um número inteiro maior ou igual a 1."),
                Map.entry("capacity=-1", "A lotação deve ser um número inteiro maior ou igual a 1."),
                Map.entry("capacity=abc", "A lotação deve ser um número inteiro maior ou igual a 1."),
                Map.entry("capacity=1000001", "A lotação deve ser no máximo 1.000.000."),
                Map.entry("price=0", "O preço deve ser maior que zero."),
                Map.entry("price=0,00", "O preço deve ser maior que zero."),
                Map.entry("price=-10", "O preço deve ser maior que zero."),
                Map.entry("price=1.000,00", "Informe o preço em reais, como 100, 100,00 ou 100.00."),
                Map.entry("price=1000000,01", "O preço deve ser no máximo R$ 1.000.000,00."),
                Map.entry("startsAt=2020-01-10T20:00", "A data de início precisa estar no futuro."),
                Map.entry("startsAt=ontem", "Data e hora de início inválidas."),
                Map.entry("startsAt=", "Informe a data e hora de início."),
                Map.entry("name=", "Informe o nome do evento."),
                Map.entry("name=" + "n".repeat(121), "O nome deve ter no máximo 120 caracteres."),
                Map.entry("venue=", "Informe o local do evento."),
                Map.entry("venue=" + "l".repeat(121), "O local deve ter no máximo 120 caracteres."));
        for (Map.Entry<String, String> c : cases.entrySet()) {
            String field = c.getKey().substring(0, c.getKey().indexOf('='));
            MvcTestResult result = post(a, "/organizador/eventos", withField(c.getKey()));
            assertThat(result).as(c.getKey()).hasStatus(422);
            assertThat(result.getResponse().getHeader("Location")).as(c.getKey()).isNull();
            String body = body(result);
            assertThat(body).as(c.getKey())
                    .contains("<p class=\"erro\" id=\"erro-" + field + "\">" + c.getValue() + "</p>")
                    .contains("<h1 id=\"form-titulo\">Novo evento</h1>")
                    .contains("action=\"/organizador/eventos\"");
            assertThat(count(body, c.getValue())).as(c.getKey()).isEqualTo(1);
            assertThat(count(body, "class=\"erro\"")).as(c.getKey()).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select count(*) from events", Integer.class)).isZero();
    }

    @Test
    void criarInvalidoPreservaOsValoresDigitados() {
        MvcTestResult result = post(a, "/organizador/eventos", "name=CT03 Show", "startsAt=" + FUTURO,
                "venue=Porão Central", "capacity=2.5", "price=99,9");
        assertThat(result).hasStatus(422).bodyText()
                .contains("value=\"CT03 Show\"")
                .contains("value=\"" + FUTURO + "\"")
                .contains("value=\"Porão Central\"")
                .contains("value=\"2.5\"")
                .contains("value=\"99,9\"");
    }

    @Test
    void criarComTodosOsCamposVaziosMostraCincoMensagens() {
        MvcTestResult result = post(a, "/organizador/eventos");
        assertThat(result).hasStatus(422);
        assertThat(count(body(result), "class=\"erro\"")).isEqualTo(5);
    }

    // ---------------------------------------------------------------- CX-01

    @Test
    void cx01OrganizadorDaSeedEntraEChegaAListaPelaAreaDoOrganizador() {
        BrowserSession browser = newBrowser();
        MvcTestResult login = browser.loginAs(a);
        assertThat(login.getResponse().getHeader("Location")).isEqualTo("/organizador");
        assertThat(browser.get("/organizador")).hasStatusOk().bodyText().contains("href=\"/organizador/eventos\"");
        assertThat(browser.get("/organizador/eventos")).hasStatusOk().bodyText().contains("Meus eventos");
    }

    @Test
    void cx01ParticipanteRecebe403EmTodasAsRotasDaArea() {
        Event event = fixtures.draftEvent(a.id());
        CurrentUser participant = testUsers.participant();
        for (String route : getRoutes(event)) {
            assertThat(mvc.get().uri(route).with(testUsers.as(participant))).as("GET " + route).hasStatus(403);
        }
        for (String route : postRoutes(event)) {
            assertThat(mvc.post().uri(route).param("name", "Invasor").with(testUsers.as(participant)).with(csrf()))
                    .as("POST " + route).hasStatus(403);
        }
        assertThat(jdbc.queryForObject("select count(*) from events", Integer.class)).isEqualTo(1);
    }

    @Test
    void cx01ParticipanteVeAPaginaAcessoNegadoNoServidor() throws Exception {
        Event event = fixtures.draftEvent(a.id());
        HttpClient client = loggedInClient(testUsers.participant());
        for (String route : getRoutes(event)) {
            HttpResponse<String> response = send(client, HttpRequest.newBuilder(uri(route)).GET().build());
            assertThat(response.statusCode()).as(route).isEqualTo(403);
            assertThat(response.body()).as(route).contains("<h1>Acesso negado</h1>");
        }
    }

    @Test
    void cx01VisitanteVaiParaOLoginNasRotasDaArea() {
        Event event = fixtures.draftEvent(a.id());
        for (String route : getRoutes(event)) {
            MvcTestResult result = mvc.get().uri(route).exchange();
            assertThat(result).as("GET " + route).hasStatus(302);
            assertThat(URI.create(result.getResponse().getHeader("Location")).getPath()).as(route)
                    .isEqualTo("/entrar");
        }
        for (String route : postRoutes(event)) {
            BrowserSession visitor = newBrowser();
            MvcTestResult result = visitor.post(route, "name=Invasor", "startsAt=" + FUTURO, "venue=X",
                    "capacity=1", "price=1");
            assertThat(result).as("POST " + route).hasStatus(302);
            assertThat(URI.create(result.getResponse().getHeader("Location")).getPath()).as(route)
                    .isEqualTo("/entrar");
        }
        assertThat(jdbc.queryForObject("select count(*) from events where name = 'Invasor'", Integer.class)).isZero();
    }

    @Test
    void cx01PostSemCsrfResponde403() {
        Event event = fixtures.draftEvent(a.id());
        BrowserSession browser = newBrowser();
        browser.loginAs(a);
        for (String route : postRoutes(event)) {
            assertThat(browser.postWithoutCsrf(route, "name=Sem token", "startsAt=" + FUTURO, "venue=X",
                    "capacity=1", "price=1")).as(route).hasStatus(403);
        }
        assertThat(jdbc.queryForObject("select status from events where id = ?", String.class, event.getId()))
                .isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("select count(*) from events", Integer.class)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- apoio

    private static List<String> getRoutes(Event event) {
        return List.of("/organizador", "/organizador/eventos", "/organizador/eventos/novo",
                "/organizador/eventos/" + event.getId(), "/organizador/eventos/" + event.getId() + "/editar");
    }

    private static List<String> postRoutes(Event event) {
        return List.of("/organizador/eventos", "/organizador/eventos/" + event.getId() + "/editar",
                "/organizador/eventos/" + event.getId() + "/publicar");
    }

    private static String[] withField(String override) {
        String field = override.substring(0, override.indexOf('=') + 1);
        List<String> fields = new java.util.ArrayList<>(List.of("name=Show", "startsAt=" + FUTURO, "venue=Porão",
                "capacity=5", "price=100"));
        fields.replaceAll(f -> f.startsWith(field) ? override : f);
        return fields.toArray(String[]::new);
    }

    MvcTestResult get(CurrentUser user, String path) {
        return mvc.get().uri(path).with(testUsers.as(user)).exchange();
    }

    MvcTestResult post(CurrentUser user, String path, String... fields) {
        var request = mvc.post().uri(path).with(testUsers.as(user)).with(csrf());
        for (String field : fields) {
            int eq = field.indexOf('=');
            request.param(field.substring(0, eq), field.substring(eq + 1));
        }
        return request.exchange();
    }

    static String eventIdFrom(MvcTestResult result) {
        String location = result.getResponse().getHeader("Location");
        Matcher matcher = EVENT_LOCATION.matcher(location == null ? "" : location);
        assertThat(matcher.matches()).as("Location " + location).isTrue();
        return matcher.group(1);
    }

    static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static int count(String body, String text) {
        return (int) body.lines().filter(line -> line.contains(text)).count();
    }

    static List<String> rowIds(String body) {
        Matcher matcher = Pattern.compile("data-evento-id=\"(evt_[a-z0-9]{8})\"").matcher(body);
        List<String> ids = new java.util.ArrayList<>();
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    static String row(String body, String eventId) {
        int start = body.indexOf("data-evento-id=\"" + eventId + "\"");
        assertThat(start).as("linha de " + eventId).isNotNegative();
        return body.substring(start, body.indexOf("</tr>", start));
    }

    private HttpClient loggedInClient(CurrentUser user) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String token = send(client, HttpRequest.newBuilder(uri("/csrf")).GET().build()).body();
        HttpResponse<String> login = send(client, HttpRequest.newBuilder(uri("/entrar"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("email=" + encode(user.email()) + "&password="
                        + encode(TestUsers.PASSWORD) + "&_csrf=" + encode(token)))
                .build());
        assertThat(login.statusCode()).isEqualTo(302);
        return client;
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
