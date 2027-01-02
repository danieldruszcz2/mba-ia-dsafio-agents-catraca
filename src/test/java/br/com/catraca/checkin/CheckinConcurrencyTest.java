package br.com.catraca.checkin;

import static br.com.catraca.checkin.CheckinOutcome.ADMITTED;
import static br.com.catraca.checkin.CheckinOutcome.ALREADY_USED;
import static br.com.catraca.checkin.CheckinOutcome.EVENT_CANCELLED;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Concorrência do check-in contra o PostgreSQL real (seção 9 da spec): a atualização condicional libera
 * a entrada uma vez só, e a reavaliação com leitura nova dá o resultado certo quando outra transação muda
 * o ingresso (ou cancela o evento) entre a leitura e a gravação. Bloqueios vistos em pg_stat_activity,
 * sem sleep fixo; timeout de 30 s por cenário.
 */
class CheckinConcurrencyTest extends IntegrationTestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final int ROUNDS = 10;
    private static final int THREADS = 20;

    @Autowired
    CheckinService checkins;
    @Autowired
    DataSource dataSource;

    private ExecutorService executor;
    private CheckinTestData data;
    private CurrentUser a;
    private Event event;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(THREADS);
        data = new CheckinTestData(jdbc);
        a = testUsers.organizerA();
        event = fixtures.publishedEvent(a.id(), 50, 10000);
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    /** (a) 10 rodadas × 20 check-ins simultâneos do mesmo código: exatamente 1 ADMITTED e 19 ALREADY_USED. */
    @Test
    void checkinsSimultaneosDoMesmoCodigoLiberamAEntradaUmaVezSo() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<CheckinOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!go.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                        throw new IllegalStateException("largada não veio");
                    }
                    return checkins.checkin(a.id(), event.getId(), ticket.getCode());
                }));
            }
            assertThat(ready.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();
            go.countDown();

            Map<CheckinOutcome, Integer> outcomes = new EnumMap<>(CheckinOutcome.class);
            for (Future<CheckinOutcome> future : futures) {
                outcomes.merge(future.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS), 1, Integer::sum);
            }
            long millis = (System.nanoTime() - start) / 1_000_000;
            System.out.printf("CheckinConcurrencyTest rodada %d/%d (%d threads, %d ms): %s%n", round, ROUNDS,
                    THREADS, millis, outcomes);

            assertThat(outcomes).as("rodada %d", round)
                    .containsOnlyKeys(ADMITTED, ALREADY_USED)
                    .containsEntry(ADMITTED, 1)
                    .containsEntry(ALREADY_USED, THREADS - 1);
            assertThat(jdbc.queryForObject("select count(*) from tickets where id = ? and checked_in_at = ?",
                    Integer.class, ticket.getId(), Timestamp.from(clock.instant()))).isEqualTo(1);
            assertThat(data.status(ticket.getId())).isEqualTo(TicketStatus.CONFIRMED);
        }
        assertThat(data.checkedInCount()).isEqualTo(ROUNDS);
    }

    /** (b) Outra transação grava checked_in_at e segura a linha; o check-in espera no UPDATE e, depois do commit, ALREADY_USED. */
    @Test
    void checkinBloqueadoPorOutroCheckinQueComitaTerminaJaUtilizado() throws Exception {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Instant other = clock.instant().minusSeconds(60);

        try (Connection tx = openTransaction()) {
            update(tx, "update tickets set checked_in_at = ? where id = ?", Timestamp.from(other), ticket.getId());

            Future<CheckinOutcome> checkin = executor.submit(
                    () -> checkins.checkin(a.id(), event.getId(), ticket.getCode()));
            waitUntilCheckinBlockedOnTicket();
            assertThat(checkin).isNotDone();

            tx.commit();
            assertThat(checkin.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(ALREADY_USED);
        }
        assertThat(data.checkedInAt(ticket.getId())).as("vale a gravação da outra transação").isEqualTo(other);
    }

    /** (c) Igual, mas a outra transação desfaz: o check-in bloqueado grava e termina ADMITTED. */
    @Test
    void checkinBloqueadoPorTransacaoQueDesfazTerminaLiberado() throws Exception {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        try (Connection tx = openTransaction()) {
            update(tx, "update tickets set checked_in_at = ? where id = ?",
                    Timestamp.from(clock.instant().minusSeconds(60)), ticket.getId());

            Future<CheckinOutcome> checkin = executor.submit(
                    () -> checkins.checkin(a.id(), event.getId(), ticket.getCode()));
            waitUntilCheckinBlockedOnTicket();
            assertThat(checkin).isNotDone();

            tx.rollback();
            assertThat(checkin.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(ADMITTED);
        }
        assertThat(data.checkedInAt(ticket.getId())).isEqualTo(clock.instant());
    }

    /**
     * (d) Uma transação simula o cancelamento da F07 (evento → CANCELLED e ingresso → REFUNDED no mesmo
     * commit) e segura as linhas; o check-in espera no UPDATE e, depois do commit, EVENT_CANCELLED, sem
     * checked_in_at.
     */
    @Test
    void checkinBloqueadoPeloCancelamentoTerminaEventoCancelado() throws Exception {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        try (Connection tx = openTransaction()) {
            assertThat(update(tx, "update events set status = 'CANCELLED', cancelled_at = now() "
                    + "where id = ? and status = 'PUBLISHED'", event.getId())).isEqualTo(1);
            assertThat(update(tx, "update tickets set status = 'REFUNDED' where id = ? and status = 'CONFIRMED'",
                    ticket.getId())).isEqualTo(1);

            Future<CheckinOutcome> checkin = executor.submit(
                    () -> checkins.checkin(a.id(), event.getId(), ticket.getCode()));
            waitUntilCheckinBlockedOnTicket();
            assertThat(checkin).isNotDone();

            tx.commit();
            assertThat(checkin.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(EVENT_CANCELLED);
        }
        assertThat(data.checkedInAt(ticket.getId())).isNull();
        assertThat(data.status(ticket.getId())).isEqualTo(TicketStatus.REFUNDED);
    }

    // ---------------------------------------------------------------- apoio

    /** Conexão própria, fora do Spring, com transação aberta (autocommit desligado). */
    private Connection openTransaction() throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        return connection;
    }

    private static int update(Connection connection, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement.executeUpdate();
        }
    }

    /** O UPDATE condicional do check-in está esperando o lock da linha do ingresso. */
    private void waitUntilCheckinBlockedOnTicket() throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("""
                    select count(*) from pg_stat_activity
                    where datname = current_database() and pid <> pg_backend_pid()
                      and wait_event_type = 'Lock'
                      and query ilike 'update tickets%checked_in_at%' and query ilike '%checked_in_at is null%'
                    """, Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("o check-in não ficou esperando o lock do ingresso");
    }
}
