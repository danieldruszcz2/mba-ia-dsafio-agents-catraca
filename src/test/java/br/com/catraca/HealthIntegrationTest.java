package br.com.catraca;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.testsupport.IntegrationTestBase;
import org.junit.jupiter.api.Test;

class HealthIntegrationTest extends IntegrationTestBase {

    @Test
    void healthAnonimoRespondeUp() {
        assertThat(mvc.get().uri("/actuator/health"))
                .hasStatusOk()
                .bodyText().isEqualTo("{\"status\":\"UP\"}");
    }

    @Test
    void subidaAplicaOV1() {
        assertThat(jdbc.queryForList(
                "select version || ' ' || success from flyway_schema_history where version is not null order by installed_rank",
                String.class))
                .startsWith("1 true");
        assertThat(jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_schema = 'public' "
                        + "and table_name in ('users', 'events', 'tickets', 'payment_jobs')", Integer.class))
                .isEqualTo(4);
    }
}
