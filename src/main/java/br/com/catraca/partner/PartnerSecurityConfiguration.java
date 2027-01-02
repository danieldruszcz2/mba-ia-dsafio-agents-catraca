package br.com.catraca.partner;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

/**
 * Cadeia de segurança própria da API de parceiros (F04.P2), só para /api/partner/**: a cadeia web da
 * F01 exclui esse caminho (matcher negado), então as duas nunca disputam a mesma requisição.
 * Stateless, sem CSRF, sem form login, sem request cache e sem anônimo. A chave é verificada pelo
 * {@link PartnerApiKeyFilter} antes de qualquer outra coisa, inclusive de rota inexistente; a regra
 * hasRole("PARTNER") e os pontos de entrada em JSON são a segunda linha de defesa (401, nunca 302/403).
 */
@Configuration(proxyBeanMethods = false)
public class PartnerSecurityConfiguration {

    public static final String PATHS = "/api/partner/**";

    @Bean
    @Order(1)
    public SecurityFilterChain partnerApiSecurityFilterChain(HttpSecurity http, PartnerProperties properties)
            throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, exception) -> PartnerErrors.write(response,
                HttpServletResponse.SC_UNAUTHORIZED, PartnerErrors.UNAUTHORIZED);
        AccessDeniedHandler denied = (request, response, exception) -> PartnerErrors.write(response,
                HttpServletResponse.SC_UNAUTHORIZED, PartnerErrors.UNAUTHORIZED);

        http
                .securityMatcher(PATHS)
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .anonymous(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new PartnerApiKeyFilter(properties), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole("PARTNER"))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(denied));
        return http.build();
    }
}
