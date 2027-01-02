package br.com.catraca.partner.web;

import br.com.catraca.partner.InvalidPartnerRequestException;
import br.com.catraca.partner.PartnerError;
import br.com.catraca.partner.PartnerErrors;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Erros da API em JSON. Vale só para os controllers de br.com.catraca.partner.web (as páginas de
 * F01, F02 e F03 continuam com o tratamento delas) e tem precedência sobre advices globais, para que
 * nenhum erro da API saia como HTML ou em outro formato.
 */
@RestControllerAdvice(basePackageClasses = PartnerApiController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PartnerApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(PartnerApiExceptionHandler.class);

    /**
     * InvalidPartnerRequestException, HttpMessageNotReadableException (JSON malformado, corpo vazio),
     * HttpMediaTypeNotSupportedException (Content-Type ausente ou não JSON) → 422 invalid_request (D1, D2).
     */
    @ExceptionHandler({InvalidPartnerRequestException.class, HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<PartnerError> invalidRequest() {
        return PartnerErrors.entity(422, PartnerErrors.INVALID_REQUEST);
    }

    /** Qualquer outra exceção → 500 internal_error, com log ERROR (sem corpo da requisição nem cartão). */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<PartnerError> unexpected(Exception exception) {
        log.error("Erro inesperado na API de parceiros: {}", route(), exception);
        return PartnerErrors.entity(500, PartnerErrors.INTERNAL_ERROR);
    }

    /** Método e caminho da requisição atual, sem query string nem corpo. */
    private static String route() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            HttpServletRequest request = servlet.getRequest();
            return request.getMethod() + " " + request.getRequestURI();
        }
        return "(rota desconhecida)";
    }
}
