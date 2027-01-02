package br.com.catraca.identity;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;

/**
 * Cadeia de segurança web: tudo menos /api/partner/** (que fica com a cadeia da F04).
 * Form login em /entrar, logout por POST /sair, CSRF ligado e sessão só por cookie.
 * As regras de rota abaixo já cobrem as rotas de F02 a F07: as features não criam regra web.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class WebSecurityConfig {

    public static final String LOGIN_PAGE = "/entrar";
    public static final String LOGOUT_URL = "/sair";
    public static final String PARTNER_API = "/api/partner/**";

    @Bean
    public SecurityFilterChain webSecurityFilterChain(HttpSecurity http, LoginSuccessHandler successHandler)
            throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        HttpSessionRequestCache requestCache = requestCache(paths);
        successHandler.setRequestCache(requestCache);

        http
                .securityMatcher(new NegatedRequestMatcher(paths.matcher(PARTNER_API)))
                .authorizeHttpRequests(auth -> auth
                        // 1. páginas de erro
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers("/error").permitAll()
                        // 2. health e estáticos
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/css/**", "/favicon.ico").permitAll()
                        // 3. entrar, cadastro e token CSRF para scripts
                        .requestMatchers(LOGIN_PAGE, "/cadastro").permitAll()
                        .requestMatchers(HttpMethod.GET, "/csrf").permitAll()
                        // 4. vitrine pública (F03; placeholder da F01 em /)
                        .requestMatchers(HttpMethod.GET, "/", "/eventos/**").permitAll()
                        // 5. compra pela vitrine (F03)
                        .requestMatchers(HttpMethod.POST, "/eventos/*/comprar").hasRole("PARTICIPANT")
                        // 6. Meus ingressos (F03)
                        .requestMatchers("/meus-ingressos", "/meus-ingressos/**").hasRole("PARTICIPANT")
                        // 7. área do organizador (F01, F02, F05, F06, F07)
                        .requestMatchers("/organizador", "/organizador/**").hasRole("ORGANIZER")
                        // 8. qualquer outra rota exige login
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage(LOGIN_PAGE)
                        .loginProcessingUrl(LOGIN_PAGE)
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .successHandler(successHandler)
                        .failureUrl(LOGIN_PAGE + "?erro"))
                .logout(logout -> logout
                        .logoutUrl(LOGOUT_URL)
                        .logoutSuccessUrl(LOGIN_PAGE + "?saiu")
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID"))
                .requestCache(cache -> cache.requestCache(requestCache));
        return http.build();
    }

    /**
     * Guarda só GET (um POST de visitante não é repetido depois do login) e devolve a página
     * guardada limpa, sem o parâmetro ?continue.
     */
    private static HttpSessionRequestCache requestCache(PathPatternRequestMatcher.Builder paths) {
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setMatchingRequestParameterName(null);
        requestCache.setRequestMatcher(paths.matcher(HttpMethod.GET, "/**"));
        return requestCache;
    }
}
