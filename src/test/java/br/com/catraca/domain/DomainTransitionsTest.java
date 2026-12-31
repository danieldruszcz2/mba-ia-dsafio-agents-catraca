package br.com.catraca.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Métodos de domínio de Event, Ticket e PaymentJob: cada transição permitida e cada recusada. */
class DomainTransitionsTest {

    private static final Instant T0 = Instant.parse("2026-12-30T15:00:00Z");
    private static final Instant STARTS = Instant.parse("2027-01-30T23:00:00Z");

    // ---------------------------------------------------------------- Event

    @Test
    void draftGeraIdEvtEEstadoInicial() {
        Event event = Event.draft(7L, "Jazz", STARTS, "Porão", 5, 10000);
        assertThat(event.getId()).matches("^evt_[a-z0-9]{8}$");
        assertThat(event.getOrganizerId()).isEqualTo(7L);
        assertThat(event.getName()).isEqualTo("Jazz");
        assertThat(event.getStartsAt()).isEqualTo(STARTS);
        assertThat(event.getVenue()).isEqualTo("Porão");
        assertThat(event.getCapacity()).isEqualTo(5);
        assertThat(event.getPriceCents()).isEqualTo(10000);
        assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(event.getPublishedAt()).isNull();
        assertThat(event.getCancelledAt()).isNull();
        assertThat(event.isCancelled()).isFalse();
        assertThat(event.isNew()).isTrue();
        assertThat(Event.draft(7L, "Jazz", STARTS, "Porão", 5, 10000).getId()).isNotEqualTo(event.getId());
    }

    @Test
    void draftComNuloLancaNpe() {
        assertThatThrownBy(() -> Event.draft(null, "a", STARTS, "b", 1, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Event.draft(1L, null, STARTS, "b", 1, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Event.draft(1L, "a", null, "b", 1, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Event.draft(1L, "a", STARTS, null, 1, 1)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void publicarRascunho() {
        Event event = draft();
        event.publish(T0);
        assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(event.getPublishedAt()).isEqualTo(T0);
    }

    @Test
    void publicarDeNovoOuCanceladoERecusado() {
        Event published = published();
        assertThatThrownBy(() -> published.publish(T0)).isInstanceOf(IllegalStateException.class);
        Event cancelled = cancelled();
        assertThatThrownBy(() -> cancelled.publish(T0)).isInstanceOf(IllegalStateException.class);
        assertThat(cancelled.getStatus()).isEqualTo(EventStatus.CANCELLED);
    }

    @Test
    void cancelarPublicado() {
        Event event = published();
        event.cancel(T0.plusSeconds(60));
        assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
        assertThat(event.getCancelledAt()).isEqualTo(T0.plusSeconds(60));
        assertThat(event.getPublishedAt()).isEqualTo(T0);
        assertThat(event.isCancelled()).isTrue();
    }

    @Test
    void cancelarRascunhoOuCanceladoERecusado() {
        Event draft = draft();
        assertThatThrownBy(() -> draft.cancel(T0)).isInstanceOf(IllegalStateException.class);
        assertThat(draft.getStatus()).isEqualTo(EventStatus.DRAFT);
        Event cancelled = cancelled();
        assertThatThrownBy(() -> cancelled.cancel(T0)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void editarRascunhoEPublicadoMantemOStatus() {
        for (Event event : new Event[] {draft(), published()}) {
            EventStatus before = event.getStatus();
            event.edit("Novo", STARTS.plusSeconds(3600), "Outro local", 9, 15000);
            assertThat(event.getStatus()).isEqualTo(before);
            assertThat(event.getName()).isEqualTo("Novo");
            assertThat(event.getStartsAt()).isEqualTo(STARTS.plusSeconds(3600));
            assertThat(event.getVenue()).isEqualTo("Outro local");
            assertThat(event.getCapacity()).isEqualTo(9);
            assertThat(event.getPriceCents()).isEqualTo(15000);
        }
    }

    @Test
    void editarCanceladoERecusado() {
        Event event = cancelled();
        assertThatThrownBy(() -> event.edit("Novo", STARTS, "Outro", 9, 15000)).isInstanceOf(IllegalStateException.class);
        assertThat(event.getName()).isEqualTo("Jazz");
    }

    // ---------------------------------------------------------------- Ticket

    @Test
    void pendingGeraIdTktEEstadoInicial() {
        Ticket ticket = Ticket.pending("evt_abcd1234", "K7Q2M9XA", 10000, TicketChannel.STOREFRONT, 3L,
                "ana@example.com", "0001", T0);
        assertThat(ticket.getId()).matches("^tkt_[a-z0-9]{8}$");
        assertThat(ticket.getEventId()).isEqualTo("evt_abcd1234");
        assertThat(ticket.getCode()).isEqualTo("K7Q2M9XA");
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.PENDING);
        assertThat(ticket.getPriceCents()).isEqualTo(10000);
        assertThat(ticket.getChannel()).isEqualTo(TicketChannel.STOREFRONT);
        assertThat(ticket.getParticipantId()).isEqualTo(3L);
        assertThat(ticket.getBuyerEmail()).isEqualTo("ana@example.com");
        assertThat(ticket.getCardLast4()).isEqualTo("0001");
        assertThat(ticket.getCreatedAt()).isEqualTo(T0);
        assertThat(ticket.getCheckedInAt()).isNull();
        assertThat(ticket.isCheckedIn()).isFalse();
        assertThat(ticket.isNew()).isTrue();
    }

    @Test
    void participanteSoNaVitrine() {
        assertThatThrownBy(() -> Ticket.pending("evt_x", "AAAAAAAA", 1, TicketChannel.STOREFRONT, null, "a@b.co", "0001", T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Ticket.pending("evt_x", "AAAAAAAA", 1, TicketChannel.PARTNER_API, 3L, "a@b.co", "0001", T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Ticket.pending("evt_x", "AAAAAAAA", 1, TicketChannel.PARTNER_API, null, "a@b.co", "0001", T0)
                .getParticipantId()).isNull();
    }

    @Test
    void cardLast4ComQuatroDigitos() {
        for (String last4 : new String[] {null, "001", "00001", "00a1"}) {
            assertThatThrownBy(() -> Ticket.pending("evt_x", "AAAAAAAA", 1, TicketChannel.PARTNER_API, null, "a@b.co",
                    last4, T0)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static final Map<String, Consumer<Ticket>> OPERATIONS = Map.of(
            "confirm", Ticket::confirm,
            "decline", Ticket::decline,
            "cancel", Ticket::cancel,
            "refund", Ticket::refund);

    private static final Map<String, Map.Entry<TicketStatus, TicketStatus>> ALLOWED = Map.of(
            "confirm", Map.entry(TicketStatus.PENDING, TicketStatus.CONFIRMED),
            "decline", Map.entry(TicketStatus.PENDING, TicketStatus.DECLINED),
            "cancel", Map.entry(TicketStatus.PENDING, TicketStatus.CANCELLED),
            "refund", Map.entry(TicketStatus.CONFIRMED, TicketStatus.REFUNDED));

    @ParameterizedTest
    @EnumSource(TicketStatus.class)
    void cadaOperacaoEmCadaStatus(TicketStatus from) {
        OPERATIONS.forEach((name, operation) -> {
            Ticket ticket = ticketIn(from);
            Map.Entry<TicketStatus, TicketStatus> allowed = ALLOWED.get(name);
            if (allowed.getKey() == from) {
                operation.accept(ticket);
                assertThat(ticket.getStatus()).as(name + " em " + from).isEqualTo(allowed.getValue());
            } else {
                assertThatThrownBy(() -> operation.accept(ticket)).as(name + " em " + from)
                        .isInstanceOf(IllegalStateException.class);
                assertThat(ticket.getStatus()).isEqualTo(from);
            }
        });
    }

    @Test
    void checkInSoEmConfirmadoEUmaVez() {
        Ticket ticket = ticketIn(TicketStatus.CONFIRMED);
        ticket.checkIn(T0);
        assertThat(ticket.getCheckedInAt()).isEqualTo(T0);
        assertThat(ticket.isCheckedIn()).isTrue();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.CONFIRMED);
        assertThatThrownBy(() -> ticket.checkIn(T0.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThat(ticket.getCheckedInAt()).isEqualTo(T0);

        Set<TicketStatus> others = EnumSet.complementOf(EnumSet.of(TicketStatus.CONFIRMED));
        for (TicketStatus status : others) {
            Ticket other = ticketIn(status);
            assertThatThrownBy(() -> other.checkIn(T0)).as("check-in em " + status)
                    .isInstanceOf(IllegalStateException.class);
            assertThat(other.getCheckedInAt()).isNull();
        }
    }

    @Test
    void estornoMantemOCheckIn() {
        Ticket ticket = ticketIn(TicketStatus.CONFIRMED);
        ticket.checkIn(T0);
        ticket.refund();
        assertThat(ticket.getStatus()).isEqualTo(TicketStatus.REFUNDED);
        assertThat(ticket.getCheckedInAt()).isEqualTo(T0);
        assertThatThrownBy(() -> ticket.checkIn(T0)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rotulosEValoresDaApi() {
        assertThat(TicketStatus.PENDING.label()).isEqualTo("pendente");
        assertThat(TicketStatus.CONFIRMED.label()).isEqualTo("confirmado");
        assertThat(TicketStatus.DECLINED.label()).isEqualTo("recusado");
        assertThat(TicketStatus.CANCELLED.label()).isEqualTo("cancelado");
        assertThat(TicketStatus.REFUNDED.label()).isEqualTo("estornado");
        assertThat(TicketStatus.PENDING.apiValue()).isEqualTo("pending");
        assertThat(TicketStatus.CONFIRMED.apiValue()).isEqualTo("confirmed");
        assertThat(TicketStatus.DECLINED.apiValue()).isEqualTo("declined");
        assertThat(TicketStatus.CANCELLED.apiValue()).isEqualTo("cancelled");
        assertThat(TicketStatus.REFUNDED.apiValue()).isEqualTo("refunded");
        assertThat(EventStatus.DRAFT.label()).isEqualTo("rascunho");
        assertThat(EventStatus.PUBLISHED.label()).isEqualTo("publicado");
        assertThat(EventStatus.CANCELLED.label()).isEqualTo("cancelado");
    }

    // ---------------------------------------------------------------- PaymentJob

    @Test
    void jobProcessadoUmaVez() {
        PaymentJob job = PaymentJob.schedule("tkt_abcd1234", PaymentOutcome.APPROVE, T0);
        assertThat(job.getId()).isNull();
        assertThat(job.getTicketId()).isEqualTo("tkt_abcd1234");
        assertThat(job.getOutcome()).isEqualTo(PaymentOutcome.APPROVE);
        assertThat(job.getDueAt()).isEqualTo(T0);
        assertThat(job.isProcessed()).isFalse();
        job.markProcessed(T0.plusSeconds(3));
        assertThat(job.isProcessed()).isTrue();
        assertThat(job.getProcessedAt()).isEqualTo(T0.plusSeconds(3));
        assertThatThrownBy(() -> job.markProcessed(T0.plusSeconds(4))).isInstanceOf(IllegalStateException.class);
        assertThat(job.getProcessedAt()).isEqualTo(T0.plusSeconds(3));
    }

    @Test
    void userCreate() {
        User user = User.create("Ana", "ana@example.com", "$2a$10$hash", Role.PARTICIPANT);
        assertThat(user.getId()).isNull();
        assertThat(user.getName()).isEqualTo("Ana");
        assertThat(user.getEmail()).isEqualTo("ana@example.com");
        assertThat(user.getPasswordHash()).isEqualTo("$2a$10$hash");
        assertThat(user.getRole()).isEqualTo(Role.PARTICIPANT);
    }

    // ---------------------------------------------------------------- apoio

    private static Event draft() {
        return Event.draft(7L, "Jazz", STARTS, "Porão", 5, 10000);
    }

    private static Event published() {
        Event event = draft();
        event.publish(T0);
        return event;
    }

    private static Event cancelled() {
        Event event = published();
        event.cancel(T0.plusSeconds(60));
        return event;
    }

    private static Ticket ticketIn(TicketStatus status) {
        Ticket ticket = Ticket.pending("evt_abcd1234", "K7Q2M9XA", 10000, TicketChannel.PARTNER_API, null,
                "parceiro@example.com", "0001", T0);
        switch (status) {
            case PENDING -> { }
            case CONFIRMED -> ticket.confirm();
            case DECLINED -> ticket.decline();
            case CANCELLED -> ticket.cancel();
            case REFUNDED -> {
                ticket.confirm();
                ticket.refund();
            }
        }
        return ticket;
    }
}
