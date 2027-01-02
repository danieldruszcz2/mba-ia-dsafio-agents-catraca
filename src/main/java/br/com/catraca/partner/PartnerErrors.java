package br.com.catraca.partner;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Códigos de erro da API de parceiros (PRD, seção 6) e as duas formas de responder com eles. */
public final class PartnerErrors {

    public static final String UNAUTHORIZED = "unauthorized";
    public static final String INVALID_REQUEST = "invalid_request";
    public static final String EVENT_NOT_AVAILABLE = "event_not_available";
    public static final String SOLD_OUT = "sold_out";
    public static final String TICKET_NOT_FOUND = "ticket_not_found";
    /** D3, fora do contrato fixo: rota ou método inexistente sob /api/partner/** (com chave válida). */
    public static final String NOT_FOUND = "not_found";
    /** D3, fora do contrato fixo: erro inesperado. */
    public static final String INTERNAL_ERROR = "internal_error";

    private PartnerErrors() {
    }

    /** ResponseEntity com o status (int, ex.: 422), Content-Type application/json e corpo PartnerError. */
    public static ResponseEntity<PartnerError> entity(int status, String code) {
        return ResponseEntity.status(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new PartnerError(code));
    }

    /**
     * Fora do MVC (filtro e pontos de entrada da segurança): status, Content-Type application/json
     * e os bytes UTF-8 de {"error":"<code>"} pelo getOutputStream(), sem charset no cabeçalho.
     * O código é sempre uma das constantes desta classe (sem caracteres que exijam escape).
     */
    public static void write(HttpServletResponse response, int status, String code) throws IOException {
        byte[] body = ("{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setContentLength(body.length);
        OutputStream out = response.getOutputStream();
        out.write(body);
        out.flush();
    }
}
