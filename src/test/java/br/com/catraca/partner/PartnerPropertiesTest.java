package br.com.catraca.partner;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * catraca.partner.api-key: mapeada de PARTNER_API_KEY por catraca-partner.properties, padrão
 * catraca-parceiro-demo; valor vazio ou só com espaços impede a subida (D11).
 */
class PartnerPropertiesTest {

    /** Contexto só com a configuração do pacote partner, sem as variáveis do processo. */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(PartnerPropertiesTest::withoutProcessEnvironment)
            .withUserConfiguration(PartnerConfiguration.class);

    @Test
    void padraoEAChaveDeDemonstracaoSemVariavel() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(PartnerProperties.class).apiKey()).isEqualTo("catraca-parceiro-demo");
            assertThat(PartnerProperties.DEMO_API_KEY).isEqualTo("catraca-parceiro-demo");
            assertThat(context.getEnvironment().getProperty("catraca.partner.api-key"))
                    .isEqualTo("catraca-parceiro-demo");
        });
    }

    @Test
    void variavelPartnerApiKeyTrocaAChave() {
        runner.withPropertyValues("PARTNER_API_KEY=outra").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(PartnerProperties.class).apiKey()).isEqualTo("outra");
        });
    }

    @Test
    void variavelVaziaImpedeASubida() {
        runner.withPropertyValues("PARTNER_API_KEY=").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "   ", "\t"})
    void variavelSoComEspacosImpedeASubida(String value) {
        runner.withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addFirst(new MapPropertySource("partner-test", Map.of("PARTNER_API_KEY", value))))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class);
                });
    }

    @Test
    void toStringNaoMostraAChave() {
        assertThat(new PartnerProperties("segredo-xyz").toString())
                .isEqualTo("PartnerProperties[apiKey=***]")
                .doesNotContain("segredo-xyz");
        runner.run(context -> assertThat(context.getBean(PartnerProperties.class).toString())
                .doesNotContain("catraca-parceiro-demo"));
    }

    private static void withoutProcessEnvironment(ConfigurableApplicationContext context) {
        context.getEnvironment().getPropertySources()
                .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    }
}
