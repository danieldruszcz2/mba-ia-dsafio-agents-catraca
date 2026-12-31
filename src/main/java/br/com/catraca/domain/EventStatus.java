package br.com.catraca.domain;

/** Status do evento, com o rótulo da interface. */
public enum EventStatus {
    DRAFT("rascunho"),
    PUBLISHED("publicado"),
    CANCELLED("cancelado");

    private final String label;

    EventStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
