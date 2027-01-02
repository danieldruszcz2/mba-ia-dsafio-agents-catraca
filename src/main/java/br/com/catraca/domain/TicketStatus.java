package br.com.catraca.domain;

/** Status do ingresso (PRD, seção 3): rótulo da interface e valor da API. */
public enum TicketStatus {
    PENDING("pendente", "pending"),
    CONFIRMED("confirmado", "confirmed"),
    DECLINED("recusado", "declined"),
    CANCELLED("cancelado", "cancelled"),
    REFUNDED("estornado", "refunded");

    private final String label;
    private final String apiValue;

    TicketStatus(String label, String apiValue) {
        this.label = label;
        this.apiValue = apiValue;
    }

    /** Rótulo da interface (PRD 3): "pendente", "confirmado", ... */
    public String label() {
        return label;
    }

    /** Valor da API (PRD 3): "pending", "confirmed", ... */
    public String apiValue() {
        return apiValue;
    }
}
