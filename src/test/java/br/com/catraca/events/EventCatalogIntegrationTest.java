package br.com.catraca.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.catraca.domain.Event;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Catálogo de eventos à venda (R02, CA-F02-03): só PUBLISHED, sem filtro por data (D2). */
class EventCatalogIntegrationTest extends IntegrationTestBase {

    @Autowired
    EventCatalog catalog;
    @Autowired
    PlatformTransactionManager transactionManager;

    private Long organizerId;

    @BeforeEach
    void setUp() {
        organizerId = testUsers.organizerA().id();
    }

    @Test
    void rascunhoForaPublicadoDentroCanceladoFora() {
        Event draft = fixtures.draftEvent(organizerId);
        Event published = fixtures.publishedEvent(organizerId);
        Event cancelled = fixtures.cancelledEvent(organizerId, 5, 10000);

        assertThat(ids(catalog.listOnSale())).containsExactly(published.getId());
        assertThat(catalog.findOnSale(draft.getId())).isEmpty();
        assertThat(catalog.findOnSale(cancelled.getId())).isEmpty();
        assertThat(catalog.findOnSale(published.getId())).map(Event::getId).contains(published.getId());
    }

    @Test
    void publicadoComDataPassadaContinuaNoCatalogo() {
        Instant now = clock.instant();
        clock.setInstant(now.minus(Duration.ofDays(60)));
        Event past = fixtures.publishedEvent(organizerId); // startsAt = agora − 30 dias
        clock.setInstant(now);
        assertThat(past.getStartsAt()).isBefore(now);

        assertThat(ids(catalog.listOnSale())).containsExactly(past.getId());
        assertThat(catalog.findOnSale(past.getId())).isPresent();
    }

    @Test
    void ordemPorInicioEDepoisPorId() {
        Instant now = clock.instant();
        clock.setInstant(now.plus(Duration.ofDays(2)));
        Event later = fixtures.publishedEvent(organizerId);
        clock.setInstant(now);
        Event sameA = fixtures.publishedEvent(organizerId);
        Event sameB = fixtures.publishedEvent(testUsers.organizerB().id());
        clock.setInstant(now.minus(Duration.ofDays(1)));
        Event earlier = fixtures.publishedEvent(organizerId);
        clock.setInstant(now);

        List<String> sameStart = List.of(sameA.getId(), sameB.getId()).stream().sorted().toList();
        assertThat(ids(catalog.listOnSale()))
                .containsExactly(earlier.getId(), sameStart.get(0), sameStart.get(1), later.getId());
        List<Event> listed = catalog.listOnSale();
        assertThat(listed).isSortedAccordingTo(Comparator.comparing(Event::getStartsAt).thenComparing(Event::getId));
    }

    @Test
    void findOnSaleVazioParaInexistente() {
        assertThat(catalog.findOnSale("evt_zzzzzzzz")).isEmpty();
        assertThat(catalog.findOnSale(null)).isEmpty();
    }

    @Test
    void findOnSaleForUpdateExigeTransacao() {
        Event published = fixtures.publishedEvent(organizerId);
        assertThatThrownBy(() -> catalog.findOnSaleForUpdate(published.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void findOnSaleForUpdateNaTransacao() {
        Event draft = fixtures.draftEvent(organizerId);
        Event published = fixtures.publishedEvent(organizerId);
        Event cancelled = fixtures.cancelledEvent(organizerId, 5, 10000);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        Optional<Event> found = tx.execute(s -> catalog.findOnSaleForUpdate(published.getId()));
        assertThat(found).map(Event::getId).contains(published.getId());
        for (String id : List.of(draft.getId(), cancelled.getId(), "evt_zzzzzzzz")) {
            Optional<Event> none = tx.execute(s -> catalog.findOnSaleForUpdate(id));
            assertThat(none).as(id).isEmpty();
        }
    }

    @Test
    void isOnSaleSoParaPublicado() {
        assertThat(EventCatalog.isOnSale(fixtures.publishedEvent(organizerId))).isTrue();
        assertThat(EventCatalog.isOnSale(fixtures.draftEvent(organizerId))).isFalse();
        assertThat(EventCatalog.isOnSale(fixtures.cancelledEvent(organizerId, 5, 10000))).isFalse();
        assertThat(EventCatalog.isOnSale(null)).isFalse();
    }

    private static List<String> ids(List<Event> events) {
        return events.stream().map(Event::getId).toList();
    }
}
