package br.com.catraca.sales;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuração do gateway simulado. {@code catraca.gateway.delay-scale} vem de
 * {@code GATEWAY_DELAY_SCALE} (catraca-sales.properties), padrão 1: o modo padrão segue os tempos
 * do PRD (seção 5). Só os testes reduzem o atraso.
 */
@ConfigurationProperties("catraca.gateway")
public record GatewayProperties(@DefaultValue("1") double delayScale) {

    /** delayScale >= 0 e finito; senão a aplicação não sobe. */
    public GatewayProperties {
        if (Double.isNaN(delayScale) || Double.isInfinite(delayScale) || delayScale < 0) {
            throw new IllegalArgumentException(
                    "catraca.gateway.delay-scale deve ser um número finito >= 0: " + delayScale);
        }
    }
}
