package br.com.catraca.partner.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.catraca.partner.PartnerProperties;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/** Apoio dos testes web da F04: chave, leitura do JSON e asserções de formato. */
final class PartnerApiTestSupport {

    static final String KEY = PartnerProperties.DEMO_API_KEY;
    static final String HEADER = "X-Api-Key";
    static final String CODE_PATTERN = "^[A-HJ-NP-Z2-9]{8}$";
    static final String TICKET_ID_PATTERN = "^tkt_[a-z0-9]{8}$";
    static final String APPROVE_FAST = "4000000000000001";
    static final String DECLINE_FAST = "4000000000000002";
    static final String APPROVE_SLOW = "4000000000000003";
    static final String DECLINE_SLOW = "4000000000000004";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PartnerApiTestSupport() {
    }

    /** Corpo da resposta como texto (UTF-8). */
    static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Corpo como objeto JSON (chaves na ordem recebida). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> object(MvcTestResult result) {
        return JSON.readValue(body(result), Map.class);
    }

    /** Corpo como array JSON de objetos. */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> array(MvcTestResult result) {
        return JSON.readValue(body(result), List.class);
    }

    /** Content-Type application/json (um ;charset=UTF-8 é aceito, como no contrato). */
    static void assertJson(MvcTestResult result, String description) {
        String contentType = result.getResponse().getContentType();
        assertThat(contentType).as(description + ": Content-Type").isNotNull();
        MediaType type = MediaType.parseMediaType(contentType);
        assertThat(type.equalsTypeAndSubtype(MediaType.APPLICATION_JSON))
                .as(description + ": Content-Type " + contentType).isTrue();
        if (type.getCharset() != null) {
            assertThat(type.getCharset()).as(description + ": charset").isEqualTo(StandardCharsets.UTF_8);
        }
    }

    /** Sem Set-Cookie, sem Location e sem sessão criada. */
    static void assertStateless(MvcTestResult result, String description) {
        assertThat(result.getResponse().getHeader("Set-Cookie")).as(description + ": Set-Cookie").isNull();
        assertThat(result.getResponse().getCookies()).as(description + ": cookies").isEmpty();
        assertThat(result.getResponse().getHeader("Location")).as(description + ": Location").isNull();
        assertThat(result.getRequest().getSession(false)).as(description + ": sessão").isNull();
    }

    /** Status, corpo exato {"error":"<code>"} e JSON, sem cookie, sem Location. */
    static void assertError(MvcTestResult result, int status, String code, String description) {
        assertThat(result.getResponse().getStatus()).as(description + ": status").isEqualTo(status);
        assertThat(body(result)).as(description + ": corpo").isEqualTo("{\"error\":\"" + code + "\"}");
        assertJson(result, description);
        assertStateless(result, description);
    }
}
