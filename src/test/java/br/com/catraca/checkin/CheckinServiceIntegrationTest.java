package br.com.catraca.checkin;

import static br.com.catraca.checkin.CheckinOutcome.ADMITTED;
import static br.com.catraca.checkin.CheckinOutcome.ALREADY_USED;
import static br.com.catraca.checkin.CheckinOutcome.EVENT_CANCELLED;
import static br.com.catraca.checkin.CheckinOutcome.INVALID;
import static br.com.catraca.checkin.CheckinOutcome.NOT_CONFIRMED;
import static br.com.catraca.checkin.CheckinTestData.APPROVE_FAST;
import static br.com.catraca.checkin.CheckinTestData.APPROVE_SLOW;
import static br.com.catraca.checkin.CheckinTestData.DECLINE_FAST;
import static br.com.catraca.checkin.CheckinTestData.PARTNER_EMAIL;
import static br.com.catraca.checkin.CheckinTestData.buy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import br.com.catraca.domain.Event;
import br.com.catraca.domain.Ticket;
import br.com.catraca.domain.TicketChannel;
import br.com.catraca.domain.TicketStatus;
import br.com.catraca.events.OrganizerEventNotFoundException;
import br.com.catraca.identity.CurrentUser;
import br.com.catraca.sales.PaymentWorker;
import br.com.catraca.sales.PurchaseCommand;
import br.com.catraca.sales.PurchaseResult;
import br.com.catraca.sales.PurchaseService;
import br.com.catraca.testsupport.AdjustableClock;
import br.com.catraca.testsupport.DomainFixtures;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * CheckinService com PostgreSQL real e triggers ativos: cada linha de R10 e cada precedência da seção 8
 * da spec, normalização, guarda de propriedade (R13), canal PARTNER_API pelo PurchaseService da F03,
 * pendente confirmado pelo worker e as restrições da F01 de que o check-in depende (seção 6).
 */
@ExtendWith(OutputCaptureExtension.class)
class CheckinServiceIntegrationTest extends IntegrationTestBase {

    @Autowired
    CheckinService checkins;
    @Autowired
    PurchaseService purchases;
    @Autowired
    PaymentWorker worker;

    private CheckinTestData data;
    private CurrentUser a;
    private CurrentUser b;
    private CurrentUser participant;
    private Event event;

    @BeforeEach
    void setUp() {
        data = new CheckinTestData(jdbc);
        a = testUsers.organizerA();
        b = testUsers.organizerB();
        participant = testUsers.participant();
        event = fixtures.publishedEvent(a.id());
    }

    // ---------------------------------------------------------------- linhas 4 e 5 de R10

    @Test
    void confirmadoLiberaUmaVezGravandoORelogioSemMudarMaisNada() {
        Ticket ticket = fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.CONFIRMED);
        Map<String, Object> ticketBefore = data.ticketRow(ticket.getId());
        Map<String, Object> eventBefore = data.eventRow(event.getId());
        assertThat(ticketBefore.get("checked_in_at")).isNull();

        assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).isEqualTo(ADMITTED);

        assertThat(data.checkedInAt(ticket.getId())).isEqualTo(AdjustableClock.DEFAULT_INSTANT);
        Map<String, Object> ticketAfter = data.ticketRow(ticket.getId());
        ticketAfter.remove("checked_in_at");
        ticketBefore.remove("checked_in_at");
        assertThat(ticketAfter).as("só checked_in_at muda: status, preço e o resto ficam iguais")
                .isEqualTo(ticketBefore);
        assertThat(ticketAfter).containsEntry("status", "CONFIRMED")
                .containsEntry("price_cents", DomainFixtures.DEFAULT_PRICE_CENTS);
        assertThat(data.eventRow(event.getId())).as("o evento não muda").isEqualTo(eventBefore);

        clock.advance(Duration.ofMinutes(5));
        assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).isEqualTo(ALREADY_USED);
        assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).isEqualTo(ALREADY_USED);
        assertThat(data.checkedInAt(ticket.getId())).as("checked_in_at gravado uma vez só")
                .isEqualTo(AdjustableClock.DEFAULT_INSTANT);
        assertThat(data.status(ticket.getId())).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.checkedInCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- linha 1 de R10

    @Test
    void codigoVazioInexistenteOuDeOutroEventoEInvalido() {
        Ticket mine = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Event otherOfA = fixtures.publishedEvent(a.id());
        Ticket ofOtherEventOfA = fixtures.ticket(otherOfA.getId(), TicketStatus.CONFIRMED);
        Event ofB = fixtures.publishedEvent(b.id());
        Ticket ofB1 = fixtures.ticket(ofB.getId(), TicketStatus.CONFIRMED);
        Ticket usedOfOther = fixtures.checkedInTicket(otherOfA.getId());
        String code = mine.getCode();

        for (String input : new String[] {null, "", "   ", "INEXIST1", "ZZZZZZZZ", code + code,
                code.substring(0, 4) + " " + code.substring(4), code.substring(0, 4) + "-" + code.substring(4),
                code.substring(0, 7), ofOtherEventOfA.getCode(), ofB1.getCode(), usedOfOther.getCode()}) {
            assertThat(checkins.checkin(a.id(), event.getId(), input)).as("[%s]", input).isEqualTo(INVALID);
        }
        assertThat(data.checkedInCount()).as("nenhuma tentativa gravou").isEqualTo(1);
        assertThat(data.checkedInAt(ofB1.getId())).isNull();
        assertThat(data.checkedInAt(ofOtherEventOfA.getId())).isNull();

        // O mesmo código continua válido no próprio evento.
        assertThat(checkins.checkin(a.id(), otherOfA.getId(), ofOtherEventOfA.getCode())).isEqualTo(ADMITTED);
        assertThat(checkins.checkin(b.id(), ofB.getId(), ofB1.getCode())).isEqualTo(ADMITTED);
        // E o de A, no evento de B (pelo organizador B), é inválido: nada se revela sobre ingressos alheios.
        assertThat(checkins.checkin(b.id(), ofB.getId(), code)).isEqualTo(INVALID);
        assertThat(data.checkedInAt(mine.getId())).isNull();
    }

    // ---------------------------------------------------------------- linha 3 de R10

    @Test
    void pendenteERecusadoNaoConfirmadosENadaEGravado() {
        Ticket pending = fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.PENDING);
        Ticket declined = fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.DECLINED);

        for (int i = 0; i < 2; i++) {
            assertThat(checkins.checkin(a.id(), event.getId(), pending.getCode())).isEqualTo(NOT_CONFIRMED);
            assertThat(checkins.checkin(a.id(), event.getId(), declined.getCode())).isEqualTo(NOT_CONFIRMED);
        }
        assertThat(data.checkedInAt(pending.getId())).isNull();
        assertThat(data.checkedInAt(declined.getId())).isNull();
        assertThat(data.status(pending.getId())).isEqualTo(TicketStatus.PENDING);
        assertThat(data.status(declined.getId())).isEqualTo(TicketStatus.DECLINED);
    }

    // ---------------------------------------------------------------- linha 2 de R10 e precedências

    @Test
    void eventoCanceladoVenceOsStatusDoIngressoMasNaoOCodigoDeOutroEvento() {
        long price = DomainFixtures.DEFAULT_PRICE_CENTS;
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Ticket used = fixtures.checkedInTicket(event.getId());
        Ticket pending = fixtures.storefrontTicket(event.getId(), participant.id(), TicketStatus.PENDING);
        Ticket declined = fixtures.ticket(event.getId(), TicketStatus.DECLINED);
        Ticket refunded = fixtures.ticket(event.getId(), TicketStatus.REFUNDED);
        Ticket refundedUsed = fixtures.ticket(event.getId(), TicketStatus.REFUNDED, TicketChannel.PARTNER_API, null,
                price, true);
        Ticket cancelled = fixtures.ticket(event.getId(), TicketStatus.CANCELLED);
        Event other = fixtures.publishedEvent(a.id());
        Ticket ofOther = fixtures.ticket(other.getId(), TicketStatus.CONFIRMED);
        Instant usedAt = data.checkedInAt(used.getId());

        fixtures.cancel(event.getId());

        for (Ticket ticket : new Ticket[] {confirmed, used, pending, declined, refunded, refundedUsed, cancelled}) {
            assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).as("%s", ticket.getStatus())
                    .isEqualTo(EVENT_CANCELLED);
        }
        assertThat(checkins.checkin(a.id(), event.getId(), ofOther.getCode())).as("1 antes de 2").isEqualTo(INVALID);
        assertThat(checkins.checkin(a.id(), event.getId(), "INEXIST1")).isEqualTo(INVALID);
        assertThat(checkins.checkin(a.id(), event.getId(), "")).isEqualTo(INVALID);

        assertThat(data.checkedInAt(confirmed.getId())).as("nada gravado no evento cancelado").isNull();
        assertThat(data.checkedInAt(used.getId())).isEqualTo(usedAt);
        assertThat(data.checkedInAt(ofOther.getId())).isNull();
        assertThat(data.status(confirmed.getId())).isEqualTo(TicketStatus.CONFIRMED);
    }

    @Test
    void rascunhoSoTemRespostaInvalida() {
        Event draft = fixtures.draftEvent(a.id());
        Ticket ofPublished = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        assertThat(checkins.checkin(a.id(), draft.getId(), ofPublished.getCode())).isEqualTo(INVALID);
        assertThat(checkins.checkin(a.id(), draft.getId(), "INEXIST1")).isEqualTo(INVALID);
        assertThat(checkins.checkin(a.id(), draft.getId(), "")).isEqualTo(INVALID);
        assertThat(data.checkedInAt(ofPublished.getId())).isNull();
    }

    @Test
    void eventoComDataPassadaAceitaCheckin() {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        clock.advance(Duration.ofDays(31)); // o evento começa em clock + 30 dias (DomainFixtures)
        Instant now = clock.instant();
        assertThat(jdbc.queryForObject("select starts_at < ? from events where id = ?", Boolean.class,
                java.sql.Timestamp.from(now), event.getId())).isTrue();

        assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).isEqualTo(ADMITTED);
        assertThat(data.checkedInAt(ticket.getId())).isEqualTo(now);
    }

    @Test
    void codigoNormalizadoComEspacosNasPontasEMinusculas() {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        String lower = ticket.getCode().toLowerCase(java.util.Locale.ROOT);

        assertThat(checkins.checkin(a.id(), event.getId(), "  " + lower + "  ")).isEqualTo(ADMITTED);
        assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).isEqualTo(ALREADY_USED);
        assertThat(checkins.checkin(a.id(), event.getId(), "\t" + lower)).isEqualTo(ALREADY_USED);
    }

    // ---------------------------------------------------------------- guarda de propriedade (R13)

    @Test
    void organizadorBEEventoInexistenteDaoAExcecaoDaF02AntesDoCodigo() {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        for (String code : new String[] {ticket.getCode(), "", null, "INEXIST1"}) {
            assertThatThrownBy(() -> checkins.checkin(b.id(), event.getId(), code)).as("B com [%s]", code)
                    .isInstanceOf(OrganizerEventNotFoundException.class);
        }
        assertThatThrownBy(() -> checkins.checkin(a.id(), "evt_zzzzzzzz", ticket.getCode()))
                .isInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> checkins.checkin(a.id(), null, ticket.getCode()))
                .isInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> checkins.checkin(null, event.getId(), ticket.getCode()))
                .isInstanceOf(OrganizerEventNotFoundException.class);
        assertThatThrownBy(() -> checkins.checkin(participant.id(), event.getId(), ticket.getCode()))
                .isInstanceOf(OrganizerEventNotFoundException.class);

        assertThat(data.checkedInAt(ticket.getId())).as("nada foi gravado").isNull();
        assertThat(checkins.checkin(a.id(), event.getId(), ticket.getCode())).isEqualTo(ADMITTED);
    }

    // ---------------------------------------------------------------- canal PARTNER_API (CX-09)

    @Test
    void ingressosDaApiPeloPurchaseServiceTemOMesmoTratamento() {
        Event big = fixtures.publishedEvent(a.id(), 20, 5000);
        PurchaseResult.Accepted approve = buy(purchases, PurchaseCommand.partner(big.getId(), PARTNER_EMAIL,
                APPROVE_FAST));
        PurchaseResult.Accepted decline = buy(purchases, PurchaseCommand.partner(big.getId(), PARTNER_EMAIL,
                DECLINE_FAST));
        PurchaseResult.Accepted slow = buy(purchases, PurchaseCommand.partner(big.getId(), PARTNER_EMAIL,
                APPROVE_SLOW));
        for (PurchaseResult.Accepted accepted : new PurchaseResult.Accepted[] {approve, decline, slow}) {
            assertThat(data.ticketRow(accepted.ticketId())).containsEntry("channel", "PARTNER_API")
                    .containsEntry("participant_id", null).containsEntry("status", "PENDING");
        }

        // Pendentes: não confirmados, e nada é gravado.
        assertThat(checkins.checkin(a.id(), big.getId(), approve.code())).isEqualTo(NOT_CONFIRMED);
        assertThat(checkins.checkin(a.id(), big.getId(), slow.code())).isEqualTo(NOT_CONFIRMED);

        worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)));
        assertThat(data.status(approve.ticketId())).isEqualTo(TicketStatus.CONFIRMED);
        assertThat(data.status(decline.ticketId())).isEqualTo(TicketStatus.DECLINED);
        assertThat(data.status(slow.ticketId())).isEqualTo(TicketStatus.CONFIRMED);

        assertThat(checkins.checkin(a.id(), big.getId(), approve.code())).isEqualTo(ADMITTED);
        assertThat(checkins.checkin(a.id(), big.getId(), approve.code())).isEqualTo(ALREADY_USED);
        assertThat(checkins.checkin(a.id(), big.getId(), decline.code())).isEqualTo(NOT_CONFIRMED);
        assertThat(checkins.checkin(a.id(), big.getId(), decline.code())).isEqualTo(NOT_CONFIRMED);
        assertThat(checkins.checkin(a.id(), big.getId(), slow.code())).as("pendente → confirmado → liberado")
                .isEqualTo(ADMITTED);
        assertThat(checkins.checkin(a.id(), event.getId(), approve.code())).as("em outro evento")
                .isEqualTo(INVALID);

        assertThat(data.checkedInAt(approve.ticketId())).isEqualTo(clock.instant());
        assertThat(data.checkedInAt(decline.ticketId())).isNull();
        assertThat(data.status(approve.ticketId())).isEqualTo(TicketStatus.CONFIRMED);
    }

    @Test
    void ingressosDaApiCriadosPelasFixturesTemOMesmoTratamento() {
        Ticket confirmed = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);
        Ticket pending = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Ticket declined = fixtures.ticket(event.getId(), TicketStatus.DECLINED);
        assertThat(confirmed.getChannel()).isEqualTo(TicketChannel.PARTNER_API);
        assertThat(confirmed.getParticipantId()).isNull();

        assertThat(checkins.checkin(a.id(), event.getId(), confirmed.getCode())).isEqualTo(ADMITTED);
        assertThat(checkins.checkin(a.id(), event.getId(), confirmed.getCode())).isEqualTo(ALREADY_USED);
        assertThat(checkins.checkin(a.id(), event.getId(), pending.getCode())).isEqualTo(NOT_CONFIRMED);
        assertThat(checkins.checkin(a.id(), event.getId(), declined.getCode())).isEqualTo(NOT_CONFIRMED);
        assertThat(data.checkedInCount()).isEqualTo(1);
    }

    @Test
    void pendenteDaVitrineConfirmadoPeloWorkerPassaASerLiberado() {
        PurchaseResult.Accepted slow = buy(purchases, PurchaseCommand.storefront(event.getId(), participant.id(),
                participant.email(), APPROVE_SLOW));

        assertThat(checkins.checkin(a.id(), event.getId(), slow.code())).isEqualTo(NOT_CONFIRMED);
        assertThat(data.checkedInAt(slow.ticketId())).isNull();

        assertThat(worker.processDueJobs(clock.instant().plus(Duration.ofMinutes(1)))).isEqualTo(1);
        assertThat(data.status(slow.ticketId())).isEqualTo(TicketStatus.CONFIRMED);

        assertThat(checkins.checkin(a.id(), event.getId(), slow.code())).isEqualTo(ADMITTED);
        assertThat(checkins.checkin(a.id(), event.getId(), slow.code())).isEqualTo(ALREADY_USED);
    }

    // ---------------------------------------------------------------- log

    @Test
    void logRegistraOResultadoSemOCodigo(CapturedOutput output) {
        Ticket ticket = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        checkins.checkin(a.id(), event.getId(), ticket.getCode());
        checkins.checkin(a.id(), event.getId(), "INEXIST1");

        assertThat(output.getAll()).contains("Check-in " + event.getId() + ": ADMITTED (" + ticket.getId() + ")")
                .contains("Check-in " + event.getId() + ": INVALID (sem ingresso)")
                .doesNotContain(ticket.getCode()).doesNotContain("INEXIST1");
    }

    // ---------------------------------------------------------------- restrições da F01 (seção 6)

    @Test
    void restricoesDaF01QueOCheckinUsaComoSegundaBarreira() {
        Ticket pending = fixtures.ticket(event.getId(), TicketStatus.PENDING);
        Ticket used = fixtures.checkedInTicket(event.getId());
        Ticket other = fixtures.ticket(event.getId(), TicketStatus.CONFIRMED);

        // Código único: a busca por código acha no máximo um ingresso.
        assertRejected(catchThrowable(() -> jdbc.update("""
                insert into tickets (id, event_id, code, status, price_cents, channel, participant_id, buyer_email,
                                     card_last4, checked_in_at, created_at)
                select 'tkt_dupdupdu', event_id, code, 'PENDING', price_cents, channel, participant_id, buyer_email,
                       card_last4, null, created_at
                from tickets where id = ?
                """, other.getId())), "23505", "tickets_code_key");
        assertThat(jdbc.queryForObject("select count(*) from pg_indexes where tablename = 'tickets' "
                + "and indexdef ilike 'create unique index%(code)%'", Integer.class)).isEqualTo(1);

        // Check-in em ingresso não confirmado e segunda gravação: SQLSTATE 23514.
        assertRejected(catchThrowable(() -> jdbc.update("update tickets set checked_in_at = now() where id = ?",
                pending.getId())), "23514", "tickets_checkin_requires_confirmed");
        assertRejected(catchThrowable(() -> jdbc.update(
                "update tickets set checked_in_at = checked_in_at + interval '1 minute' where id = ?",
                used.getId())), "23514", "tickets_checkin_once");
        assertRejected(catchThrowable(() -> jdbc.update("update tickets set checked_in_at = null where id = ?",
                used.getId())), "23514", "tickets_checkin_once");

        // O status não volta a CONFIRMED: a reavaliação nunca reencontra um ingresso elegível.
        Ticket refunded = fixtures.ticket(event.getId(), TicketStatus.REFUNDED);
        assertRejected(catchThrowable(() -> jdbc.update("update tickets set status = 'CONFIRMED' where id = ?",
                refunded.getId())), "23514", "tickets_status_transition");
        assertRejected(catchThrowable(() -> jdbc.update("update tickets set status = 'PENDING' where id = ?",
                other.getId())), "23514", "tickets_status_transition");

        // Estorno de quem já entrou é aceito e mantém o checked_in_at (cancelamento da F07).
        Instant usedAt = data.checkedInAt(used.getId());
        fixtures.refund(used.getId());
        assertThat(data.status(used.getId())).isEqualTo(TicketStatus.REFUNDED);
        assertThat(data.checkedInAt(used.getId())).isEqualTo(usedAt);
    }

    private static void assertRejected(Throwable error, String sqlState, String constraint) {
        assertThat(error).as("esperava recusa %s", constraint).isNotNull();
        PSQLException psql = CheckinTestData.psql(error);
        assertThat(psql.getSQLState()).as("SQLSTATE de %s", constraint).isEqualTo(sqlState);
        assertThat(psql.getServerErrorMessage()).isNotNull();
        assertThat(psql.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
    }
}
