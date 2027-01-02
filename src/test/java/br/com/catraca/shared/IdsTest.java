package br.com.catraca.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class IdsTest {

    private static final int N = 10_000;

    @Test
    void idsDeEventoCasamOFormato() {
        Pattern pattern = Pattern.compile("^evt_[a-z0-9]{8}$");
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < N; i++) {
            String id = Ids.newEventId();
            assertThat(id).matches(pattern);
            seen.add(id);
        }
        assertThat(seen).hasSize(N);
    }

    @Test
    void idsDeIngressoCasamOFormato() {
        Pattern pattern = Pattern.compile("^tkt_[a-z0-9]{8}$");
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < N; i++) {
            String id = Ids.newTicketId();
            assertThat(id).matches(pattern);
            seen.add(id);
        }
        assertThat(seen).hasSize(N);
    }

    @Test
    void codigosUsamSoOAlfabetoSemAmbiguidade() {
        Pattern pattern = Pattern.compile("^[A-HJ-NP-Z2-9]{8}$");
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < N; i++) {
            String code = Ids.newTicketCode();
            assertThat(code).matches(pattern).hasSize(Ids.TICKET_CODE_LENGTH);
            for (char c : code.toCharArray()) {
                assertThat(Ids.TICKET_CODE_ALPHABET).contains(String.valueOf(c));
            }
            seen.add(code);
        }
        assertThat(seen).hasSize(N);
    }

    @Test
    void constantes() {
        assertThat(Ids.EVENT_PREFIX).isEqualTo("evt_");
        assertThat(Ids.TICKET_PREFIX).isEqualTo("tkt_");
        assertThat(Ids.TICKET_CODE_ALPHABET).isEqualTo("ABCDEFGHJKLMNPQRSTUVWXYZ23456789").hasSize(32);
        assertThat(Ids.TICKET_CODE_LENGTH).isEqualTo(8);
    }
}
