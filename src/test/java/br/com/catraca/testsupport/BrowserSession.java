package br.com.catraca.testsupport;

import br.com.catraca.identity.CurrentUser;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Navegador simulado sobre o MockMvc: guarda a sessão (MockHttpSession, trocada quando o
 * servidor a invalida ou recria), obtém o token em GET /csrf e o envia como _csrf nos POSTs.
 * Não segue redirects.
 */
public class BrowserSession {

    private final MockMvcTester mvc;
    /** Sessão que o "navegador" conhece (o cookie JSESSIONID); null antes de o servidor criar uma. */
    private MockHttpSession session;

    public BrowserSession(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    public MvcTestResult get(String path) {
        return exchange(mvc.get().uri(path));
    }

    /** POST de formulário; fields no formato "campo=valor"; inclui _csrf da sessão. */
    public MvcTestResult post(String path, String... fields) {
        String token = csrfToken();
        return exchange(form(path, fields).param("_csrf", token));
    }

    public MvcTestResult postWithoutCsrf(String path, String... fields) {
        return exchange(form(path, fields));
    }

    /** POST /entrar com email e password; devolve o 302 do Spring Security. */
    public MvcTestResult login(String email, String password) {
        return post("/entrar", "email=" + email, "password=" + password);
    }

    /** login(user.email(), TestUsers.PASSWORD). */
    public MvcTestResult loginAs(CurrentUser user) {
        return login(user.email(), TestUsers.PASSWORD);
    }

    /** POST /sair com CSRF. */
    public MvcTestResult logout() {
        return post("/sair");
    }

    /** Token atual da sessão (GET /csrf). */
    public String csrfToken() {
        MvcTestResult result = get("/csrf");
        if (result.getResponse().getStatus() != 200) {
            throw new IllegalStateException("GET /csrf respondeu " + result.getResponse().getStatus());
        }
        try {
            return result.getResponse().getContentAsString();
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sessão atual (para inspeção nos testes); null se o servidor ainda não criou nenhuma. */
    public MockHttpSession session() {
        return session;
    }

    private MockMvcRequestBuilder form(String path, String... fields) {
        MockMvcRequestBuilder request = mvc.post().uri(path).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        for (String field : fields) {
            int eq = field.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("Campo sem '=': " + field);
            }
            request.param(field.substring(0, eq), field.substring(eq + 1));
        }
        return request;
    }

    private MvcTestResult exchange(MockMvcRequestBuilder request) {
        if (session != null) {
            // Como o cookie de sessão de um navegador: o servidor vê o id pedido (e o troca no login).
            MockHttpSession known = session;
            request.session(known).with(r -> {
                r.setRequestedSessionId(known.getId());
                r.setRequestedSessionIdFromCookie(true);
                return r;
            });
        }
        MvcTestResult result = request.exchange();
        HttpSession current = result.getRequest().getSession(false);
        session = current instanceof MockHttpSession mock && !mock.isInvalid() ? mock : null;
        return result;
    }
}
