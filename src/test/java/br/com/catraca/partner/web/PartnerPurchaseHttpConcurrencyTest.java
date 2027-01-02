package br.com.catraca.partner.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.events.SeatService;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.partner.PartnerProperties;
import br.com.catraca.testsupport.IntegrationTestBase;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;

/**
 * R07 pela API, de ponta a ponta (CX-07): servidor real (RANDOM_PORT), 30 requisições HTTP liberadas
 * juntas num evento novo de lotação 5, em duas rodadas → exatamente 5 × 202 e 25 × 409. Passa por
 * Tomcat, filtro da chave, controller, Jackson, pool de conexões e lock do evento (F03). Confere também
 * a premissa de dimensionamento da spec (seção 9) na configuração efetiva.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class PartnerPurchaseHttpConcurrencyTest extends IntegrationTestBase {

    /** Rodadas, cada uma num evento novo; -Dcatraca.partner.concorrencia.rodadas=20 repete a prova (plano, E5). */
    static final int ROUNDS = Integer.getInteger("catraca.partner.concorrencia.rodadas", 2);
    static final int REQUESTS = 30;
    static final int CAPACITY = 5;
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    static final Duration ROUND_LIMIT = Duration.ofSeconds(10);

    @LocalServerPort
    int port;
    @Autowired
    SeatService seatService;
    @Autowired
    DataSource dataSource;
    @Autowired
    ApplicationContext context;

    private ExecutorService executor;
    private HttpClient client;
    private CurrentUser organizer;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(REQUESTS);
        client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        organizer = testUsers.organizerA();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(30, TimeUnit.SECONDS);
        client.close();
    }

    @Test
    void trintaComprasSimultaneasPelaApiEmLotacaoCincoDuasRodadas() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Event event = fixtures.publishedEvent(organizer.id(), CAPACITY, 5000);

            long started = System.nanoTime();
            List<HttpResponse<String>> responses = runRound(event.getId());
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

            Map<Integer, Long> statuses = responses.stream()
                    .collect(Collectors.groupingBy(HttpResponse::statusCode, Collectors.counting()));
            System.out.printf("PartnerPurchaseHttpConcurrencyTest rodada %d (%s): status=%s em %d ms%n", round,
                    event.getId(), statuses, elapsed.toMillis());

            assertThat(statuses).as("rodada %d", round).containsOnlyKeys(202, 409);
            assertThat(statuses.get(202)).as("rodada %d: 202", round).isEqualTo(CAPACITY);
            assertThat(statuses.get(409)).as("rodada %d: 409", round).isEqualTo(REQUESTS - CAPACITY);
            assertThat(elapsed).as("rodada %d: duração", round).isLessThan(ROUND_LIMIT);
            for (HttpResponse<String> response : responses) {
                assertThat(response.headers().firstValue("Content-Type").orElse(""))
                        .startsWith("application/json");
                if (response.statusCode() == 409) {
                    assertThat(response.body()).isEqualTo("{\"error\":\"sold_out\"}");
                } else {
                    assertThat(response.body()).contains("\"status\":\"pending\"").contains("\"ticketId\":\"tkt_")
                            .contains("\"code\":\"");
                }
                assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
            }

            Map<String, Object> row = jdbc.queryForMap("""
                    select count(*) as total,
                           count(*) filter (where status in ('PENDING', 'CONFIRMED')) as occupying,
                           count(*) filter (where channel = 'PARTNER_API' and participant_id is null) as partner,
                           count(distinct code) as codes
                      from tickets where event_id = ?""", event.getId());
            assertThat(row).as("rodada %d: ingressos", round)
                    .containsEntry("total", (long) CAPACITY)
                    .containsEntry("occupying", (long) CAPACITY)
                    .containsEntry("partner", (long) CAPACITY)
                    .containsEntry("codes", (long) CAPACITY);
            assertThat(seatService.occupiedSeats(event.getId())).isEqualTo(CAPACITY);
            assertThat(jdbc.queryForObject("select count(*) from payment_jobs j join tickets t on t.id = j.ticket_id "
                    + "where t.event_id = ?", Integer.class, event.getId())).isEqualTo(CAPACITY);
        }
    }

    @Test
    void premissaDeDimensionamentoNaConfiguracaoEfetiva() {
        HikariDataSource hikari = unwrapHikari(dataSource);
        assertThat(hikari.getMaximumPoolSize()).as("Hikari maximum-pool-size").isGreaterThanOrEqualTo(5);
        assertThat(hikari.getConnectionTimeout()).as("Hikari connection-timeout (ms)").isGreaterThanOrEqualTo(10_000);

        TomcatWebServer server = (TomcatWebServer) ((WebServerApplicationContext) context).getWebServer();
        AbstractProtocol<?> protocol = (AbstractProtocol<?>) server.getTomcat().getConnector().getProtocolHandler();
        assertThat(protocol.getMaxThreads()).as("server.tomcat.threads.max").isGreaterThanOrEqualTo(REQUESTS);
        System.out.printf("PartnerPurchaseHttpConcurrencyTest premissa: pool=%d connectionTimeout=%dms "
                + "tomcatMaxThreads=%d%n", hikari.getMaximumPoolSize(), hikari.getConnectionTimeout(),
                protocol.getMaxThreads());
    }

    private List<HttpResponse<String>> runRound(String eventId) throws Exception {
        CountDownLatch ready = new CountDownLatch(REQUESTS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + "/api/partner/events/" + eventId + "/purchases"))
                    .timeout(REQUEST_TIMEOUT)
                    .header("X-Api-Key", PartnerProperties.DEMO_API_KEY)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"buyerEmail\":\"pico." + i + "@exemplo.test\",\"cardNumber\":\"4000000000000001\"}"))
                    .build();
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await();
                return client.send(request, HttpResponse.BodyHandlers.ofString());
            }));
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).as("threads prontas").isTrue();
        start.countDown();
        List<HttpResponse<String>> responses = new ArrayList<>();
        for (Future<HttpResponse<String>> future : futures) {
            responses.add(future.get(REQUEST_TIMEOUT.toSeconds() + 5, TimeUnit.SECONDS));
        }
        return responses;
    }

    private static HikariDataSource unwrapHikari(DataSource dataSource) {
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException("DataSource não é Hikari: " + dataSource.getClass(), e);
        }
    }
}
