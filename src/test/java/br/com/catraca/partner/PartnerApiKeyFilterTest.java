package br.com.catraca.partner;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** PartnerApiKeyFilter: chave exata, em tempo constante; 401 JSON sem chamar a cadeia; ROLE_PARTNER com a chave certa. */
class PartnerApiKeyFilterTest {

    private static final String KEY = PartnerProperties.DEMO_API_KEY;
    private static final String UNAUTHORIZED_BODY = "{\"error\":\"unauthorized\"}";

    private final PartnerApiKeyFilter filter = new PartnerApiKeyFilter(new PartnerProperties(KEY));
    private final AtomicInteger chainCalls = new AtomicInteger();
    private final AtomicReference<Authentication> authenticationInChain = new AtomicReference<>();
    private final FilterChain chain = (request, response) -> {
        chainCalls.incrementAndGet();
        authenticationInChain.set(SecurityContextHolder.getContext().getAuthentication());
    };

    @BeforeEach
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void semCabecalhoResponde401() throws Exception {
        MockHttpServletResponse response = filter(request(null));
        assertUnauthorized(response);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",                              // cabeçalho presente e vazio
            "errada",
            "catraca-parceiro-dem",          // mesmo prefixo, um caractere a menos
            "catraca-parceiro-demo0",        // um caractere a mais
            "CATRACA-PARCEIRO-DEMO",         // maiúsculas
            "Catraca-parceiro-demo",
            " catraca-parceiro-demo",        // sem trim
            "catraca-parceiro-demo ",
            "catraca-parceiro-dema"})        // mesmo tamanho, último caractere diferente
    void chaveInvalidaResponde401SemChamarACadeia(String key) throws Exception {
        MockHttpServletResponse response = filter(request(key));
        assertUnauthorized(response);
    }

    @Test
    void chaveCertaAutenticaComRolePartnerEChamaACadeiaUmaVez() throws Exception {
        MockHttpServletResponse response = filter(request(KEY));

        assertThat(chainCalls).hasValue(1);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEmpty();
        Authentication authentication = authenticationInChain.get();
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo("partner");
        assertThat(authentication.getCredentials()).isNull();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly(PartnerApiKeyFilter.AUTHORITY);
        assertThat(PartnerApiKeyFilter.AUTHORITY).isEqualTo("ROLE_PARTNER");
    }

    @Test
    void chaveConfiguradaDiferenteDaDemonstracao() throws Exception {
        PartnerApiKeyFilter custom = new PartnerApiKeyFilter(new PartnerProperties("outra-chave"));

        MockHttpServletResponse demo = new MockHttpServletResponse();
        custom.doFilter(request(KEY), demo, chain);
        assertThat(demo.getStatus()).isEqualTo(401);
        assertThat(chainCalls).hasValue(0);

        MockHttpServletResponse ok = new MockHttpServletResponse();
        custom.doFilter(request("outra-chave"), ok, chain);
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(chainCalls).hasValue(1);
    }

    @Test
    void cabecalhoSemDiferencaDeMaiusculasNoNome() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/partner/events");
        request.addHeader("x-api-key", KEY);
        filter(request);
        assertThat(chainCalls).hasValue(1);
        assertThat(PartnerApiKeyFilter.HEADER).isEqualTo("X-Api-Key");
    }

    private MockHttpServletResponse filter(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static MockHttpServletRequest request(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/partner/events");
        if (key != null) {
            request.addHeader(PartnerApiKeyFilter.HEADER, key);
        }
        return request;
    }

    private void assertUnauthorized(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).isEqualTo(UNAUTHORIZED_BODY);
        assertThat(response.getContentType()).isEqualTo("application/json");
        assertThat(response.getHeader("WWW-Authenticate")).isNull();
        assertThat(chainCalls).hasValue(0);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
