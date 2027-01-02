package br.com.catraca.dashboard.web;

import br.com.catraca.dashboard.DashboardService;
import br.com.catraca.dashboard.DashboardSummary;
import br.com.catraca.events.web.ManagementContext;
import br.com.catraca.events.web.ManagementSection;
import br.com.catraca.shared.Money;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Seção "Painel" da página de gestão da F02 (F06.P1 b): os seis números de R12 do evento. Entra pelo
 * ponto de extensão ManagementSection (key "painel", ordem 100, reservadas pela F02), em todos os
 * status do evento (appliesTo padrão). A guarda de propriedade é a da página (requireOwned → 404).
 */
@Component
class DashboardSection implements ManagementSection {

    static final String KEY = "painel";
    static final int ORDER = 100;
    static final String TEMPLATE = "dashboard/secao";

    private final DashboardService dashboardService;

    DashboardSection(DashboardService dashboardService) {
        this.dashboardService = Objects.requireNonNull(dashboardService, "dashboardService");
    }

    /** Vira o id HTML "secao-painel" (F02). */
    @Override
    public String key() {
        return KEY;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public String template() {
        return TEMPLATE;
    }

    /**
     * Dados prontos para o fragmento (open-in-view=false): números crus e receita já formatada por
     * shared.Money ("R$ 350,00", espaço comum). Roda na transação readOnly de ManagementPage.render.
     */
    @Override
    public Map<String, Object> model(ManagementContext context) {
        DashboardSummary summary = dashboardService.summary(context.event().getId());
        Map<String, Object> data = new HashMap<>();
        data.put("confirmados", summary.confirmed());
        data.put("pendentes", summary.pending());
        data.put("checkins", summary.checkins());
        data.put("vagasDisponiveis", summary.availableSeats());
        data.put("receita", Money.format(summary.revenueCents()));
        data.put("estornados", summary.refunded());
        return data;
    }
}
