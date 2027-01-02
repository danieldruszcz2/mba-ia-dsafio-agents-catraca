package br.com.catraca.shared;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Relógio injetável: todo código que precisa de "agora" injeta Clock (nunca Instant.now()). */
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    /** Clock.system(DateTimes.ZONE). Nos testes, AdjustableClock (@Primary) vence. */
    @Bean
    public Clock clock() {
        return Clock.system(DateTimes.ZONE);
    }
}
