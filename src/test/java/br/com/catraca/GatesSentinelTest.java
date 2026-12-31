package br.com.catraca;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Prova que uma falha de teste chega ao código de saída do gates.sh:
 * passa por padrão e falha com -Dcatraca.gates.falhar=true.
 */
class GatesSentinelTest {

    @Test
    void passaAMenosQueAFalhaSejaForcada() {
        boolean falhar = Boolean.parseBoolean(System.getProperty("catraca.gates.falhar", "false"));
        assertThat(falhar)
                .as("sentinela forçada a falhar com -Dcatraca.gates.falhar=true")
                .isFalse();
    }
}
