package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.EventStatus;
import br.com.catraca.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Guarda de propriedade (R13, CA-F02-08). */
class OrganizerEventsIntegrationTest extends IntegrationTestBase {

    @Autowired
    OrganizerEvents organizerEvents;
    @Autowired
    PlatformTransactionManager transactionManager;

    private Long a;
    private Long b;
    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        a = testUsers.organizerA().id();
        b = testUsers.organizerB().id();
        tx = new TransactionTemplate(transactionManager);
    }

    @ParameterizedTest
    @EnumSource(EventStatus.class)
    void donoPassaEmQualquerStatus(EventStatus status) {
        Event event = fixtures.event(a, status, 5, 10000);
        assertThat(organizerEvents.requireOwned(a, event.getId()).getId()).isEqualTo(event.getId());
        Event locked = tx.execute(s -> organizerEvents.requireOwnedForUpdate(a, event.getId()));
        assertThat(locked.getId()).isEqualTo(event.getId());
        assertThat(locked.getStatus()).isEqualTo(status);
    }

    @Test
    void outroOrganizadorEInexistenteDaoAMesmaExcecao() {
        Event event = fixtures.publishedEvent(a);

        assertThatThrownBy(() -> organizerEvents.requireOwned(b, event.getId()))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class)
                .hasMessageNotContaining(event.getId());
        assertThatThrownBy(() -> organizerEvents.requireOwned(a, "evt_zzzzzzzz"))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class)
                .hasMessage("Evento não encontrado");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> organizerEvents.requireOwnedForUpdate(b, event.getId())))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> organizerEvents.requireOwnedForUpdate(a, "evt_zzzzzzzz")))
                .isExactlyInstanceOf(OrganizerEventNotFoundException.class);
    }

    @Test
    void organizadorOuIdNulosDao404() {
        Event event = fixtures.draftEvent(a);
        assertThatThrownBy(() -> organizerEvents.requireOwned(null, event.getId()))
                .isInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> organizerEvents.requireOwned(a, null))
                .isInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> organizerEvents.requireOwnedForUpdate(a, null)))
                .isInstanceOf(OrganizerEventNotFoundException.class);
    }

    @Test
    void requireOwnedForUpdateExigeTransacao() {
        Event event = fixtures.draftEvent(a);
        assertThatThrownBy(() -> organizerEvents.requireOwnedForUpdate(a, event.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void requireOwnedForUpdateTravaALinhaDoEvento() {
        Event event = fixtures.draftEvent(a);
        Boolean lockedInside = tx.execute(s -> {
            organizerEvents.requireOwnedForUpdate(a, event.getId());
            return jdbc.queryForObject("""
                    select count(*) > 0 from pg_locks l join pg_class c on c.oid = l.relation
                    where c.relname = 'events' and l.mode = 'RowShareLock' and l.pid = pg_backend_pid()
                    """, Boolean.class);
        });
        // O JdbcTemplate participa da mesma transação (mesma conexão) e vê o lock do FOR UPDATE.
        assertThat(lockedInside).isTrue();
    }
}
