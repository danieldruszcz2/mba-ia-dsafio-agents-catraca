package br.com.catraca.partner;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Objects;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Filtro da cadeia da API. NÃO é bean do Spring: é criado dentro do método da SecurityFilterChain.
 * (Um Filter anotado como @Component seria registrado pelo Spring Boot como filtro de servlet
 * em todas as URLs e responderia 401 também na vitrine e na área do organizador.)
 * <p>
 * Chave ausente, vazia ou diferente da configurada → 401 {"error":"unauthorized"} sem chamar o resto
 * da cadeia; chave certa → autenticação "partner" com ROLE_PARTNER. Comparação exata (sem trim,
 * sensível a maiúsculas) em tempo constante. Nenhum log contém a chave recebida nem a configurada.
 */
public final class PartnerApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Api-Key";
    public static final String AUTHORITY = "ROLE_PARTNER";
    static final String PRINCIPAL = "partner";

    private final byte[] expected;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public PartnerApiKeyFilter(PartnerProperties properties) {
        Objects.requireNonNull(properties, "properties");
        this.expected = properties.apiKey().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String received = request.getHeader(HEADER);
        if (received == null || received.isEmpty()
                // Recebida como primeiro argumento: o tempo do isEqual depende só do tamanho dela.
                || !MessageDigest.isEqual(received.getBytes(StandardCharsets.UTF_8), expected)) {
            PartnerErrors.write(response, HttpServletResponse.SC_UNAUTHORIZED, PartnerErrors.UNAUTHORIZED);
            return;
        }
        SecurityContext context = securityContextHolderStrategy.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(PRINCIPAL, null,
                List.of(new SimpleGrantedAuthority(AUTHORITY))));
        securityContextHolderStrategy.setContext(context);
        chain.doFilter(request, response);
    }
}
