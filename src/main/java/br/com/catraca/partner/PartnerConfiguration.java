package br.com.catraca.partner;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/**
 * Configuração do pacote partner: a chave da API (catraca-partner.properties, sem editar a
 * configuração da F01, no mesmo padrão do catraca-sales.properties da F03).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PartnerProperties.class)
@PropertySource("classpath:catraca-partner.properties")
public class PartnerConfiguration {
}
