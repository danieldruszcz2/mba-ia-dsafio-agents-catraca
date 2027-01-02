package br.com.catraca.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;

/**
 * catraca.gateway.delay-scale: mapeado de GATEWAY_DELAY_SCALE por catraca-sales.properties,
 * padrão 1; valor negativo ou não finito impede a subida.
 */
class GatewayPropertiesTest {

    /** Contexto só com a configuração do pacote sales, sem as variáveis do processo (os gates definem 0.01). */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(GatewayPropertiesTest::withoutProcessEnvironment)
            .withUserConfiguration(SalesConfiguration.class);

    @Test
    void padraoEUmSemVariavelDefinida() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(GatewayProperties.class).delayScale()).isEqualTo(1.0);
            assertThat(context.getEnvironment().getProperty("catraca.gateway.delay-scale")).isEqualTo("1");
        });
    }

    @Test
    void variavelGatewayDelayScale() {
        runner.withPropertyValues("GATEWAY_DELAY_SCALE=0.5").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(GatewayProperties.class).delayScale()).isEqualTo(0.5);
        });
        runner.withPropertyValues("GATEWAY_DELAY_SCALE=0").run(context ->
                assertThat(context.getBean(GatewayProperties.class).delayScale()).isZero());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "-0.01", "NaN", "Infinity", "abc"})
    void valorInvalidoImpedeASubida(String value) {
        runner.withPropertyValues("GATEWAY_DELAY_SCALE=" + value).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void construtorRecusaValorInvalido() {
        assertThat(new GatewayProperties(0.01).delayScale()).isEqualTo(0.01);
        assertThatThrownBy(() -> new GatewayProperties(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GatewayProperties(Double.NaN)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GatewayProperties(Double.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void withoutProcessEnvironment(ConfigurableApplicationContext context) {
        context.getEnvironment().getPropertySources()
                .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    }
}
