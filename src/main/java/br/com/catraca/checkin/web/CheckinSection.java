package br.com.catraca.checkin.web;

import br.com.catraca.checkin.CheckinOutcome;
import br.com.catraca.events.web.ManagementContext;
import br.com.catraca.events.web.ManagementSection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Seção de check-in da página de gestão (ponto de extensão da F02): key "checkin" e ordem 200, reservadas
 * pela F02, em todos os status do evento (decisão D4). Mostra a mensagem de R10 do flash
 * {@link #FLASH_OUTCOME}, posto pelo {@link CheckinController} depois do POST (PRG).
 */
@Component
class CheckinSection implements ManagementSection {

    /** Flash com o CheckinOutcome do último check-in (prefixado pela key, regra 3 da F02.P4). */
    static final String FLASH_OUTCOME = "checkinOutcome";

    @Override
    public String key() {
        return "checkin";
    }

    @Override
    public int order() {
        return 200;
    }

    @Override
    public String template() {
        return "checkin/secao";
    }

    /** eventId, e message = CheckinOutcome.message() do flash "checkinOutcome" (null sem flash). Não consulta o banco. */
    @Override
    public Map<String, Object> model(ManagementContext context) {
        Map<String, Object> data = new HashMap<>();
        data.put("eventId", context.event().getId());
        Object outcome = context.attributes().get(FLASH_OUTCOME);
        data.put("message", outcome instanceof CheckinOutcome checkin ? checkin.message() : null);
        return data;
    }
}
