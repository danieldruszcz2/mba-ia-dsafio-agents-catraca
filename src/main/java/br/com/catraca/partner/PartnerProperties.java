package br.com.catraca.partner;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Chave de parceiro ({@code catraca.partner.api-key}, de {@code PARTNER_API_KEY} por
 * catraca-partner.properties). Padrão = chave de demonstração publicada no README. Valor vazio ou só
 * com espaços impede a subida.
 */
@ConfigurationProperties("catraca.partner")
@Validated
public record PartnerProperties(@NotBlank @DefaultValue(PartnerProperties.DEMO_API_KEY) String apiKey) {

    public static final String DEMO_API_KEY = "catraca-parceiro-demo";

    /** Nunca mostra a chave: PartnerProperties[apiKey=***]. */
    @Override
    public String toString() {
        return "PartnerProperties[apiKey=***]";
    }
}
