package br.com.catraca.events.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.EventForm;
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
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
 * Páginas da F02 com Spring Security ativo (spec F02, seção 7): lista, criação, página de gestão,
 * edição, publicação, evento cancelado (409), evento de outro organizador (404) e CX-01.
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

    // ---------------------------------------------------------------- página de gestão (R04)

    @Test
    void paginaDeGestaoComResumoEIdsDaSpec() {
        String id = eventIdFrom(post(a, "/organizador/eventos", "name=Jazz no Porão", "startsAt=" + FUTURO,
                "venue=Porão", "capacity=5", "price=100"));

        MvcTestResult page = get(a, "/organizador/eventos/" + id);

        assertThat(page).hasStatusOk().hasViewName(ManagementPage.VIEW).bodyText()
                .contains("<h1 id=\"evento-nome\">Jazz no Porão</h1>")
                .contains("<dl id=\"evento-resumo\">")
                .contains("<dd id=\"evento-status\">rascunho</dd>")
                .contains("<dd id=\"evento-inicio\">05/12/2030 21:00</dd>")
                .contains("<dd id=\"evento-local\">Porão</dd>")
                .contains("<dd id=\"evento-lotacao\">5</dd>")
                .contains("<dd id=\"evento-preco\">R$ 100,00</dd>")
                .contains("<dd id=\"evento-vagas-ocupadas\">0</dd>")
                .contains("<dd id=\"evento-vagas-disponiveis\">5</dd>")
                .contains("<div id=\"evento-acoes\">")
                .contains("href=\"/organizador/eventos\"");
    }

    @Test
    void vagasDoResumoVemDoCalculoDeVagas() {
        Event event = fixtures.publishedEvent(a.id(), 10, 10000);
        for (var status : List.of(TicketStatus.PENDING,
                TicketStatus.PENDING, TicketStatus.CONFIRMED,
                TicketStatus.CONFIRMED, TicketStatus.CONFIRMED,
                TicketStatus.DECLINED, TicketStatus.CANCELLED,
                TicketStatus.REFUNDED)) {
            fixtures.ticket(event.getId(), status);
        }
        assertThat(get(a, "/organizador/eventos/" + event.getId())).bodyText()
                .contains("<dd id=\"evento-lotacao\">10</dd>")
                .contains("<dd id=\"evento-vagas-ocupadas\">5</dd>")
                .contains("<dd id=\"evento-vagas-disponiveis\">5</dd>");

        fixtures.cancel(event.getId());
        assertThat(get(a, "/organizador/eventos/" + event.getId())).hasStatusOk().bodyText()
                .contains("<dd id=\"evento-status\">cancelado</dd>")
                .contains("<dd id=\"evento-vagas-disponiveis\">0</dd>");
    }

    @Test
    void acoesConformeOStatus() {
        Event draft = fixtures.draftEvent(a.id());
        Event published = fixtures.publishedEvent(a.id());
        Event cancelled = fixtures.cancelledEvent(a.id(), 5, 10000);

        assertThat(get(a, "/organizador/eventos/" + draft.getId())).bodyText()
                .contains("<a id=\"acao-editar\" href=\"/organizador/eventos/" + draft.getId() + "/editar\">Editar</a>")
                .contains("<form id=\"acao-publicar\" method=\"post\" action=\"/organizador/eventos/" + draft.getId()
                        + "/publicar\">")
                .contains("<dd id=\"evento-status\">rascunho</dd>");
        assertThat(get(a, "/organizador/eventos/" + published.getId())).bodyText()
                .contains("id=\"acao-editar\"")
                .doesNotContain("id=\"acao-publicar\"")
                .doesNotContain("/publicar")
                .contains("<dd id=\"evento-status\">publicado</dd>");
        assertThat(get(a, "/organizador/eventos/" + cancelled.getId())).hasStatusOk().bodyText()
                .doesNotContain("id=\"acao-editar\"")
                .doesNotContain("id=\"acao-publicar\"")
                .doesNotContain("/organizador/eventos/" + cancelled.getId() + "/editar")
                .doesNotContain("/organizador/eventos/" + cancelled.getId() + "/publicar")
                .contains("<dd id=\"evento-status\">cancelado</dd>");
    }

    @Test
    void urlPropriaDeCadaEventoLinkadaNaLista() {
        Event one = fixtures.draftEvent(a.id());
        Event two = fixtures.draftEvent(a.id());
        assertThat(get(a, "/organizador/eventos")).bodyText()
                .contains("href=\"/organizador/eventos/" + one.getId() + "\"")
                .contains("href=\"/organizador/eventos/" + two.getId() + "\"");
        assertThat(get(a, "/organizador/eventos/" + one.getId())).bodyText().contains(one.getId())
                .doesNotContain(two.getId());
    }

    // ---------------------------------------------------------------- editar

    @Test
    void edicaoPrePreenchida() {
        String id = eventIdFrom(post(a, "/organizador/eventos", "name=CT10 Show", "startsAt=" + FUTURO,
                "venue=Porão", "capacity=5", "price=12345,67"));
        assertThat(get(a, "/organizador/eventos/" + id + "/editar")).hasStatusOk().bodyText()
                .contains("<title>Editar evento · Catraca</title>")
                .contains("<h1 id=\"form-titulo\">Editar evento</h1>")
                .contains("action=\"/organizador/eventos/" + id + "/editar\"")
                .contains("name=\"_csrf\"")
                .contains("value=\"CT10 Show\"")
                .contains("value=\"2030-12-05T21:00\"")
                .contains("value=\"Porão\"")
                .contains("value=\"5\"")
                .contains("value=\"12345,67\"");
    }

    @Test
    void edicaoValidaRedirecionaEAtualizaAPagina() {
        Event event = fixtures.draftEvent(a.id());
        MvcTestResult result = post(a, "/organizador/eventos/" + event.getId() + "/editar", "name=CT10 novo",
                "startsAt=2031-01-15T19:00", "venue=Teatro Novo", "capacity=7", "price=120,50");
        assertThat(result).hasStatus(302);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/organizador/eventos/" + event.getId());

        assertThat(get(a, "/organizador/eventos/" + event.getId())).bodyText()
                .contains("<h1 id=\"evento-nome\">CT10 novo</h1>")
                .contains("<dd id=\"evento-inicio\">15/01/2031 19:00</dd>")
                .contains("<dd id=\"evento-local\">Teatro Novo</dd>")
                .contains("<dd id=\"evento-lotacao\">7</dd>")
                .contains("<dd id=\"evento-preco\">R$ 120,50</dd>")
                .contains("<dd id=\"evento-status\">rascunho</dd>");
    }

    @Test
    void edicaoInvalidaResponde422NoFormularioDeEdicao() {
        Event event = fixtures.publishedEvent(a.id());
        MvcTestResult result = post(a, "/organizador/eventos/" + event.getId() + "/editar", "name=Editado",
                "startsAt=2020-01-10T20:00", "venue=Porão", "capacity=5", "price=100");
        assertThat(result).hasStatus(422).bodyText()
                .contains("<p class=\"erro\" id=\"erro-startsAt\">A data de início precisa estar no futuro.</p>")
                .contains("<h1 id=\"form-titulo\">Editar evento</h1>")
                .contains("action=\"/organizador/eventos/" + event.getId() + "/editar\"")
                .contains("value=\"Editado\"")
                .contains("value=\"2020-01-10T20:00\"");
        assertThat(result.getResponse().getHeader("Location")).isNull();
        assertThat(jdbc.queryForObject("select name from events where id = ?", String.class, event.getId()))
                .isEqualTo("Evento de teste");
    }

    @Test
    void edicaoAbaixoDasVagasOcupadasResponde422ComN() {
        Event event = fixtures.publishedEvent(a.id(), 5, 10000);
        fixtures.ticket(event.getId(), TicketStatus.PENDING);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        MvcTestResult below = post(a, "/organizador/eventos/" + event.getId() + "/editar", editFields(event, "2"));
        assertThat(below).hasStatus(422).bodyText().contains(
                "<p class=\"erro\" id=\"erro-capacity\">A lotação não pode ficar menor que as vagas ocupadas (3).</p>");
        assertThat(post(a, "/organizador/eventos/" + event.getId() + "/editar", editFields(event, "3")))
                .hasStatus(302);
        assertThat(get(a, "/organizador/eventos/" + event.getId())).bodyText()
                .contains("<dd id=\"evento-vagas-disponiveis\">0</dd>");
        assertThat(post(a, "/organizador/eventos/" + event.getId() + "/editar", editFields(event, "8")))
                .hasStatus(302);
        assertThat(get(a, "/organizador/eventos/" + event.getId())).bodyText()
                .contains("<dd id=\"evento-vagas-disponiveis\">5</dd>");
    }

    @Test
    void eventoCujaDataJaPassouMostraAEdicaoMasRecusaOEnvio() {
        Event event = fixtures.publishedEvent(a.id());
        clock.setInstant(event.getStartsAt().plus(Duration.ofDays(1)));

        assertThat(get(a, "/organizador/eventos/" + event.getId() + "/editar")).hasStatusOk().bodyText()
                .contains("value=\"2027-01-29T12:00\"");
        MvcTestResult result = post(a, "/organizador/eventos/" + event.getId() + "/editar", "name=Evento de teste",
                "startsAt=2027-01-29T12:00", "venue=Local de teste", "capacity=6", "price=150");
        assertThat(result).hasStatus(422).bodyText().contains("A data de início precisa estar no futuro.");
        assertThat(jdbc.queryForMap("select capacity, price_cents from events where id = ?", event.getId()))
                .containsEntry("capacity", 10).containsEntry("price_cents", 10000L);
    }

    // ---------------------------------------------------------------- publicar

    @Test
    void publicarRedirecionaEDepoisFicaSemOFormulario() {
        Event event = fixtures.draftEvent(a.id());
        MvcTestResult first = post(a, "/organizador/eventos/" + event.getId() + "/publicar");
        assertThat(first).hasStatus(302);
        assertThat(first.getResponse().getHeader("Location")).isEqualTo("/organizador/eventos/" + event.getId());
        assertThat(get(a, "/organizador/eventos/" + event.getId())).bodyText()
                .contains("<dd id=\"evento-status\">publicado</dd>").doesNotContain("id=\"acao-publicar\"");
        Timestamp publishedAt = jdbc.queryForObject("select published_at from events where id = ?",
                Timestamp.class, event.getId());
        assertThat(publishedAt.toInstant()).isEqualTo(clock.instant());

        clock.advance(Duration.ofMinutes(5));
        MvcTestResult second = post(a, "/organizador/eventos/" + event.getId() + "/publicar");
        assertThat(second).hasStatus(302);
        assertThat(jdbc.queryForObject("select published_at from events where id = ?", Timestamp.class,
                event.getId())).isEqualTo(publishedAt);
    }

    // ---------------------------------------------------------------- cancelado (R11)

    @Test
    void canceladoResponde409EmEditarEPublicarSemMudarNada() {
        Event event = fixtures.cancelledEvent(a.id(), 5, 10000);
        Map<String, Object> before = jdbc.queryForMap("select * from events where id = ?", event.getId());

        MvcTestResult getEdit = get(a, "/organizador/eventos/" + event.getId() + "/editar");
        assertThat(getEdit).hasStatus(409).bodyText()
                .contains("Evento cancelado não pode ser editado nem publicado.")
                .contains("href=\"/organizador/eventos/" + event.getId() + "\"")
                .doesNotContain("name=\"capacity\"");
        MvcTestResult postEdit = post(a, "/organizador/eventos/" + event.getId() + "/editar", "name=Editado",
                "startsAt=" + FUTURO, "venue=Outro", "capacity=50", "price=999");
        assertThat(postEdit).hasStatus(409).bodyText().contains("Evento cancelado não pode ser editado nem publicado.");
        MvcTestResult invalidEdit = post(a, "/organizador/eventos/" + event.getId() + "/editar", "name=",
                "startsAt=" + FUTURO, "venue=", "capacity=0", "price=0");
        assertThat(invalidEdit).as("409 antes de 422").hasStatus(409);
        MvcTestResult publish = post(a, "/organizador/eventos/" + event.getId() + "/publicar");
        assertThat(publish).hasStatus(409).bodyText().contains("Evento cancelado não pode ser editado nem publicado.");

        assertThat(jdbc.queryForMap("select * from events where id = ?", event.getId())).isEqualTo(before);
    }

    // ---------------------------------------------------------------- outro organizador (R13)

    @Test
    void outroOrganizadorRecebe404SemNenhumDadoEmTodasAsRotas() {
        String id = eventIdFrom(post(a, "/organizador/eventos", "name=CT11 secreto", "startsAt=" + FUTURO,
                "venue=Local Secreto", "capacity=5", "price=123,45"));
        Map<String, Object> before = jdbc.queryForMap("select * from events where id = ?", id);
        List<MvcTestResult> responses = List.of(
                get(b, "/organizador/eventos/" + id),
                get(b, "/organizador/eventos/" + id + "/editar"),
                post(b, "/organizador/eventos/" + id + "/editar", "name=Sequestrado", "startsAt=" + FUTURO,
                        "venue=Outro", "capacity=9", "price=1"),
                post(b, "/organizador/eventos/" + id + "/editar", "name=", "startsAt=x", "venue=", "capacity=0",
                        "price=0"),
                post(b, "/organizador/eventos/" + id + "/publicar"),
                get(b, "/organizador/eventos/evt_zzzzzzzz"),
                get(b, "/organizador/eventos/evt_zzzzzzzz/editar"),
                post(b, "/organizador/eventos/evt_zzzzzzzz/publicar"));
        for (MvcTestResult response : responses) {
            String path = response.getRequest().getRequestURI();
            assertThat(response).as(path).hasStatus(404).hasViewName("events/nao-encontrado");
            assertThat(count(body(response), "Evento não encontrado.")).as(path).isEqualTo(1);
            assertThat(body(response)).as(path)
                    .doesNotContain(id).doesNotContain("CT11 secreto").doesNotContain("Local Secreto")
                    .doesNotContain("123,45").doesNotContain("Sequestrado").doesNotContain("evt_zzzzzzzz");
        }
        assertThat(body(get(b, "/organizador/eventos"))).doesNotContain(id).doesNotContain("CT11 secreto");
        assertThat(jdbc.queryForMap("select * from events where id = ?", id)).isEqualTo(before);
    }

    @Test
    void canceladoDeOutroOrganizadorResponde404EnaoO409() {
        Event event = fixtures.cancelledEvent(a.id(), 5, 10000);
        assertThat(get(b, "/organizador/eventos/" + event.getId() + "/editar")).hasStatus(404);
        assertThat(post(b, "/organizador/eventos/" + event.getId() + "/editar", "name=X")).hasStatus(404);
        assertThat(post(b, "/organizador/eventos/" + event.getId() + "/publicar")).hasStatus(404);
    }

    // ---------------------------------------------------------------- apoio

    private static String[] editFields(Event event, String capacity) {
        EventForm form = EventForm.of(event);
        return new String[] {"name=" + form.getName(), "startsAt=" + form.getStartsAt(), "venue=" + form.getVenue(),
                "capacity=" + capacity, "price=" + form.getPrice()};
    }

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
        List<String> fields = new ArrayList<>(List.of("name=Show", "startsAt=" + FUTURO, "venue=Porão",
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
        List<String> ids = new ArrayList<>();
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
