package br.com.catraca.domain;

import static br.com.catraca.domain.PgErrors.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.shared.Ids;
import br.com.catraca.testsupport.IntegrationTestBase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SchemaIntegrationTest extends IntegrationTestBase {

    private DbRows rows;
    private long organizerId;
    private long participantId;
    private String eventId;

    @BeforeEach
    void setUp() {
        rows = new DbRows(jdbc);
        organizerId = rows.user("ORGANIZER");
        participantId = rows.user("PARTICIPANT");
        eventId = rows.event(organizerId, "PUBLISHED");
    }

    @Test
    void tabelas() {
        assertThat(jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public' order by 1", String.class))
                .containsExactly("events", "flyway_schema_history", "payment_jobs", "tickets", "users");
    }

    @Test
    void colunasETipos() {
        assertThat(columns("users")).containsExactly(
                Map.entry("id", "bigint NO"),
                Map.entry("name", "character varying(100) NO"),
                Map.entry("email", "character varying(254) NO"),
                Map.entry("password_hash", "character varying(100) NO"),
                Map.entry("role", "character varying(20) NO"));
        assertThat(columns("events")).containsExactly(
                Map.entry("id", "character varying(12) NO"),
                Map.entry("organizer_id", "bigint NO"),
                Map.entry("name", "character varying(120) NO"),
                Map.entry("starts_at", "timestamp with time zone NO"),
                Map.entry("venue", "character varying(120) NO"),
                Map.entry("capacity", "integer NO"),
                Map.entry("price_cents", "bigint NO"),
                Map.entry("status", "character varying(20) NO"),
                Map.entry("published_at", "timestamp with time zone YES"),
                Map.entry("cancelled_at", "timestamp with time zone YES"));
        assertThat(columns("tickets")).containsExactly(
                Map.entry("id", "character varying(12) NO"),
                Map.entry("event_id", "character varying(12) NO"),
                Map.entry("code", "character varying(8) NO"),
                Map.entry("status", "character varying(20) NO"),
                Map.entry("price_cents", "bigint NO"),
                Map.entry("channel", "character varying(20) NO"),
                Map.entry("participant_id", "bigint YES"),
                Map.entry("buyer_email", "character varying(254) NO"),
                Map.entry("card_last4", "character varying(4) NO"),
                Map.entry("checked_in_at", "timestamp with time zone YES"),
                Map.entry("created_at", "timestamp with time zone NO"));
        assertThat(columns("payment_jobs")).containsExactly(
                Map.entry("id", "bigint NO"),
                Map.entry("ticket_id", "character varying(12) NO"),
                Map.entry("outcome", "character varying(10) NO"),
                Map.entry("due_at", "timestamp with time zone NO"),
                Map.entry("processed_at", "timestamp with time zone YES"));
    }

    @Test
    void identidadeEPadroes() {
        assertThat(jdbc.queryForList("""
                select table_name || '.' || column_name from information_schema.columns
                where table_schema = 'public' and is_identity = 'YES' order by 1
                """, String.class)).containsExactly("payment_jobs.id", "users.id");
        assertThat(jdbc.queryForObject("""
                select column_default from information_schema.columns
                where table_name = 'events' and column_name = 'status'
                """, String.class)).startsWith("'DRAFT'");
    }

    @Test
    void capacidadeZeroERecusada() {
        assertRejected(() -> insertEvent("DRAFT", 0, 10000, false, false), "23514", "events_capacity_check");
    }

    @Test
    void precoZeroDoEventoERecusado() {
        assertRejected(() -> insertEvent("DRAFT", 1, 0, false, false), "23514", "events_price_cents_check");
    }

    @Test
    void statusDeEventoDesconhecidoERecusado() {
        assertRejected(() -> insertEvent("ARCHIVED", 1, 100, true, false), "23514", "events_status_check");
    }

    @Test
    void publishedAtECancelledAtIncoerentesSaoRecusados() {
        assertRejected(() -> insertEvent("DRAFT", 1, 100, true, false), "23514", "events_published_at_check");
        assertRejected(() -> insertEvent("PUBLISHED", 1, 100, false, false), "23514", "events_published_at_check");
        assertRejected(() -> insertEvent("CANCELLED", 1, 100, true, false), "23514", "events_cancelled_at_check");
        assertRejected(() -> insertEvent("PUBLISHED", 1, 100, true, true), "23514", "events_cancelled_at_check");
        insertEvent("DRAFT", 1, 100, false, false);
        insertEvent("PUBLISHED", 1, 100, true, false);
        insertEvent("CANCELLED", 1, 100, true, true);
    }

    @Test
    void papelDesconhecidoERecusado() {
        assertRejected(() -> jdbc.update(
                "insert into users (name, email, password_hash, role) values ('X', 'x@y.co', 'h', 'ADMIN')"),
                "23514", "users_role_check");
    }

    @Test
    void emailDuplicadoERecusado() {
        jdbc.update("insert into users (name, email, password_hash, role) values ('X', 'dup@y.co', 'h', 'PARTICIPANT')");
        assertRejected(() -> jdbc.update(
                "insert into users (name, email, password_hash, role) values ('Y', 'dup@y.co', 'h', 'ORGANIZER')"),
                "23505", "users_email_key");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "CONFIRMED", "DECLINED", "CANCELLED", "REFUNDED"})
    void insertDeIngressoEmCadaStatusEAceito(String status) {
        String id = rows.ticket(eventId, status);
        assertThat(jdbc.queryForObject("select status from tickets where id = ?", String.class, id)).isEqualTo(status);
    }

    @Test
    void statusDeIngressoDesconhecidoERecusado() {
        assertRejected(() -> insertTicket("USED", "ABCDEFGH", 100, "PARTNER_API", null, "0001", false),
                "23514", "tickets_status_check");
    }

    @Test
    void precoZeroDoIngressoERecusado() {
        assertRejected(() -> insertTicket("PENDING", "ABCDEFGH", 0, "PARTNER_API", null, "0001", false),
                "23514", "tickets_price_cents_check");
    }

    @Test
    void codigoMinusculoOuDe7CaracteresERecusado() {
        assertRejected(() -> insertTicket("PENDING", "abcdefgh", 100, "PARTNER_API", null, "0001", false),
                "23514", "tickets_code_format");
        assertRejected(() -> insertTicket("PENDING", "ABCDEFG", 100, "PARTNER_API", null, "0001", false),
                "23514", "tickets_code_format");
        insertTicket("PENDING", "AB01XY9Z", 100, "PARTNER_API", null, "0001", false);
    }

    @Test
    void codigoDuplicadoERecusado() {
        insertTicket("PENDING", "K7Q2M9XA", 100, "PARTNER_API", null, "0001", false);
        assertRejected(() -> insertTicket("CONFIRMED", "K7Q2M9XA", 100, "PARTNER_API", null, "0002", false),
                "23505", "tickets_code_key");
    }

    @Test
    void canalEParticipanteIncoerentesSaoRecusados() {
        assertRejected(() -> insertTicket("PENDING", "AAAAAAA1", 100, "STOREFRONT", null, "0001", false),
                "23514", "tickets_channel_participant_check");
        assertRejected(() -> insertTicket("PENDING", "AAAAAAA2", 100, "PARTNER_API", participantId, "0001", false),
                "23514", "tickets_channel_participant_check");
        assertRejected(() -> insertTicket("PENDING", "AAAAAAA3", 100, "BOX_OFFICE", null, "0001", false),
                "23514", "tickets_channel_check");
        insertTicket("PENDING", "AAAAAAA4", 100, "STOREFRONT", participantId, "0001", false);
    }

    @Test
    void cardLast4InvalidoERecusado() {
        assertRejected(() -> insertTicket("PENDING", "BBBBBBB1", 100, "PARTNER_API", null, "001", false),
                "23514", "tickets_card_last4_check");
        assertRejected(() -> insertTicket("PENDING", "BBBBBBB2", 100, "PARTNER_API", null, "00a1", false),
                "23514", "tickets_card_last4_check");
    }

    @Test
    void checkInSoEmConfirmadoOuEstornado() {
        for (String status : List.of("PENDING", "DECLINED", "CANCELLED")) {
            assertRejected(() -> insertTicket(status, Ids.newTicketCode(), 100, "PARTNER_API", null, "0001", true),
                    "23514", "tickets_checked_in_status_check");
        }
        insertTicket("CONFIRMED", Ids.newTicketCode(), 100, "PARTNER_API", null, "0001", true);
        insertTicket("REFUNDED", Ids.newTicketCode(), 100, "PARTNER_API", null, "0001", true);
    }

    @Test
    void jobDePagamentoUnicoPorIngressoEComOutcomeValido() {
        String ticketId = rows.ticket(eventId, "PENDING");
        jdbc.update("insert into payment_jobs (ticket_id, outcome, due_at) values (?, 'APPROVE', now())", ticketId);
        assertRejected(() -> jdbc.update(
                "insert into payment_jobs (ticket_id, outcome, due_at) values (?, 'DECLINE', now())", ticketId),
                "23505", "payment_jobs_ticket_key");
        String other = rows.ticket(eventId, "PENDING");
        assertRejected(() -> jdbc.update(
                "insert into payment_jobs (ticket_id, outcome, due_at) values (?, 'MAYBE', now())", other),
                "23514", "payment_jobs_outcome_check");
    }

    @Test
    void indices() {
        assertThat(jdbc.queryForList("""
                select indexname from pg_indexes where schemaname = 'public'
                and indexname in ('tickets_code_key', 'tickets_event_status_idx', 'payment_jobs_pending_due_idx',
                                  'users_email_key', 'payment_jobs_ticket_key', 'events_organizer_idx',
                                  'tickets_participant_idx')
                order by 1
                """, String.class)).containsExactly("events_organizer_idx", "payment_jobs_pending_due_idx",
                "payment_jobs_ticket_key", "tickets_code_key", "tickets_event_status_idx", "tickets_participant_idx",
                "users_email_key");
        assertThat(indexDef("tickets_event_status_idx")).endsWith("(event_id, status)");
        assertThat(indexDef("payment_jobs_pending_due_idx"))
                .contains("(due_at)")
                .endsWith("WHERE (processed_at IS NULL)");
    }

    @Test
    void triggersSoDeUpdate() {
        assertThat(jdbc.queryForList("""
                select event_object_table || ' ' || trigger_name || ' ' || action_timing || ' ' || event_manipulation
                from information_schema.triggers where trigger_schema = 'public' order by 1
                """, String.class)).containsExactly(
                "events events_guard BEFORE UPDATE",
                "tickets tickets_guard BEFORE UPDATE");
    }

    private Map<String, String> columns(String table) {
        Map<String, String> result = new LinkedHashMap<>();
        jdbc.query("""
                select column_name, data_type, character_maximum_length, is_nullable
                from information_schema.columns where table_schema = 'public' and table_name = ?
                order by ordinal_position
                """, rs -> {
            String type = rs.getString("data_type");
            Object length = rs.getObject("character_maximum_length");
            result.put(rs.getString("column_name"),
                    type + (length != null ? "(" + length + ")" : "") + " " + rs.getString("is_nullable"));
        }, table);
        return result;
    }

    private String indexDef(String name) {
        return jdbc.queryForObject("select indexdef from pg_indexes where indexname = ?", String.class, name);
    }

    private void insertEvent(String status, int capacity, long price, boolean published, boolean cancelled) {
        jdbc.update("""
                insert into events (id, organizer_id, name, starts_at, venue, capacity, price_cents, status,
                                    published_at, cancelled_at)
                values (?, ?, 'E', now(), 'L', ?, ?, ?, case when ? then now() end, case when ? then now() end)
                """, Ids.newEventId(), organizerId, capacity, price, status, published, cancelled);
    }

    private void insertTicket(String status, String code, long price, String channel, Long participant, String last4,
                              boolean checkedIn) {
        jdbc.update("""
                insert into tickets (id, event_id, code, status, price_cents, channel, participant_id, buyer_email,
                                     card_last4, checked_in_at)
                values (?, ?, ?, ?, ?, ?, ?, 'x@y.co', ?, case when ? then now() end)
                """, Ids.newTicketId(), eventId, code, status, price, channel, participant, last4, checkedIn);
    }
}
