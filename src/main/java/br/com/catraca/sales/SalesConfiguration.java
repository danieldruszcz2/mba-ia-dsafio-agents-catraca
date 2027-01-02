package br.com.catraca.sales;

import br.com.catraca.shared.Ids;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Configuração do pacote sales: agendamento do worker de pagamento, propriedades do gateway
 * (catraca-sales.properties, sem editar a configuração da F01) e a fonte padrão do código do ingresso.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(GatewayProperties.class)
@PropertySource("classpath:catraca-sales.properties")
public class SalesConfiguration {

    /** Código do ingresso pelo gerador único do sistema (shared.Ids). */
    @Bean
    TicketCodeSource ticketCodeSource() {
        return Ids::newTicketCode;
    }
}
